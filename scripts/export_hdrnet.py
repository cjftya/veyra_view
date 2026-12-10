#!/usr/bin/env python3
"""Export a 256x256 sRGB HDRNetCurves checkpoint for local validation."""
import argparse
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from PIL import Image
import tensorflow as tf
from tensorflow.core.protobuf.meta_graph_pb2 import MetaGraphDef
import tf2onnx

EDGE = 16
DEPTH = 8
PREFIX = "eval/inference/"


def frozen_branch(nodes, reader, output, input_edge, shape, overrides=None):
    """Keep the checkpoint's evaluation operators and substitute constant weights."""
    graph = tf.Graph()
    with graph.as_default():
        input_tensor = tf.compat.v1.placeholder(tf.float32, shape=shape, name="input")
    extracted = graph.as_graph_def()
    included = set()
    overrides = overrides or {}

    def visit(name):
        if name in included:
            return
        original = nodes[name]
        weight = name.removesuffix("/read")
        if name in overrides or (name.endswith("/read") and reader.has_tensor(weight)):
            data = overrides[name] if name in overrides else reader.get_tensor(weight)
            node = extracted.node.add(name=name, op="Const")
            tensor = tf.make_tensor_proto(data)
            node.attr["dtype"].type = tensor.dtype
            node.attr["value"].tensor.CopyFrom(tensor)
        else:
            inputs = []
            for edge in original.input:
                if edge == input_edge:
                    inputs.append("input:0")
                else:
                    visit(edge.lstrip("^").split(":")[0])
                    inputs.append(edge)
            node = extracted.node.add()
            node.CopyFrom(original)
            node.ClearField("input")
            node.input.extend(inputs)
            node.ClearField("device")
            for attribute in ("_class", "_output_shapes"):
                if attribute in node.attr:
                    del node.attr[attribute]
        included.add(name)

    visit(output.split(":")[0])
    with tf.Graph().as_default() as graph:
        tf.import_graph_def(extracted, name="")
    return graph


def flatten_grid(grid):
    # Reference [B,Y,X,Z,output,input+bias] -> [B,input+bias,Z,Y,X,output].
    return grid.transpose(0, 5, 3, 1, 2, 4).reshape(1, -1)


def guide_parameters(reader):
    def read(name):
        return reader.get_tensor("inference/guide/" + name).squeeze()

    matrix = np.column_stack((read("ccm").T, read("ccm_bias")))
    mix = np.append(read("channel_mixing/weights"), read("channel_mixing/biases"))
    return np.concatenate((matrix.ravel(), read("shifts").T.ravel(), read("slopes").T.ravel(), mix))


def evaluate_guide(rgb, parameters):
    matrix, shifts, slopes, mix = np.split(parameters, (12, 60, 108))
    matrix = matrix.reshape(3, 4)
    ccm = rgb @ matrix[:, :3].T + matrix[:, 3]
    curves = np.maximum(ccm[..., None, :] - shifts.reshape(16, 3), 0) * slopes.reshape(16, 3)
    return np.clip(curves.sum(axis=-2) @ mix[:3] + mix[3], 0, 1)


def render(rgb, coefficients, guide, fp16=False):
    """Host implementation of the app's packed atlas slicing and affine transform."""
    atlas = coefficients.reshape(4, DEPTH, EDGE, EDGE, 3)
    if fp16:
        atlas = atlas.astype(np.float16).astype(np.float32)
    height, width = rgb.shape[:2]
    x, y = np.meshgrid(np.arange(width, dtype=np.float32), np.arange(height, dtype=np.float32))
    x = np.clip((x + .5) * EDGE / width - .5, 0, EDGE - 1)
    y = np.clip((y + .5) * EDGE / height - .5, 0, EDGE - 1)
    depth = evaluate_guide(rgb, guide) * DEPTH - .5
    i, j, k = (np.floor(v).astype(np.int32) for v in (x, y, depth))
    a, b, d = ((v - index).astype(np.float32) for v, index in zip((x, y, depth), (i, j, k)))
    planes = np.zeros((4, height, width, 3), np.float32)
    right = np.minimum(i + 1, EDGE - 1)
    bottom = np.minimum(j + 1, EDGE - 1)
    for z, distance in ((k, d), (k + 1, 1 - d)):
        z = z.clip(0, DEPTH - 1)
        top = atlas[:, z, j, i] * (1 - a[..., None]) + atlas[:, z, j, right] * a[..., None]
        lower = atlas[:, z, bottom, i] * (1 - a[..., None]) + atlas[:, z, bottom, right] * a[..., None]
        weight = np.maximum(1 - np.sqrt(distance * distance + 1e-8), 0)
        planes += (top * (1 - b[..., None]) + lower * b[..., None]) * weight[..., None]
    return np.clip((rgb[..., None, :] @ planes[:3].transpose(1, 2, 0, 3)).squeeze(-2) + planes[3], 0, 1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--checkpoint", type=Path, required=True, help="TF checkpoint prefix, without .index/.meta")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--image", type=Path, action="append", default=[])
    args = parser.parse_args()
    tf.config.threading.set_intra_op_parallelism_threads(2)
    tf.config.threading.set_inter_op_parallelism_threads(1)
    meta = MetaGraphDef.FromString(Path(str(args.checkpoint) + ".meta").read_bytes())
    nodes = {node.name: node for node in meta.graph_def.node}
    params = {
        name: tf.make_ndarray(nodes[name].attr["value"].tensor).item()
        for name in ("model_name", "net_input_size", "spatial_bin", "luma_bins")
    }
    if params != {"model_name": b"HDRNetCurves", "net_input_size": 256, "spatial_bin": EDGE, "luma_bins": DEPTH}:
        parser.error(f"Unsupported HDRNet checkpoint geometry or guide: {params}")
    reader = tf.train.load_checkpoint(str(args.checkpoint))
    coefficient_ref = next(n for n in meta.collection_def["packed_coefficients"].node_list.value if n.startswith(PREFIX))
    first_conv = nodes[PREFIX + "coefficients/splat/conv1/convolution"]
    graph = frozen_branch(nodes, reader, coefficient_ref, first_conv.input[0], (1, 256, 256, 3))
    with graph.as_default():
        grid = graph.get_tensor_by_name(coefficient_ref)
        tf.reshape(tf.transpose(grid, (0, 5, 3, 1, 2, 4)), (1, 4 * DEPTH * EDGE * EDGE * 3), name="coefficients")

    # Only the coefficients reach ONNX. The custom slicing op is outside the exported branch.
    converter_input = graph.as_graph_def()
    model, _ = tf2onnx.convert.from_graph_def(
        converter_input, input_names=["input:0"], output_names=["coefficients:0"],
        opset=17, tensors_to_rename={"input:0": "input", "coefficients:0": "coefficients"},
    )
    args.output.mkdir(parents=True, exist_ok=True)
    destination = args.output / "hdrnet.onnx"
    onnx.checker.check_model(model)
    onnx.save(model, destination)
    guide = guide_parameters(reader)
    guide.astype("<f4").tofile(args.output / "hdrnet-guide.f32")

    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    runtime = ort.InferenceSession(str(destination), sess_options=options, providers=["CPUExecutionProvider"])
    config = tf.compat.v1.ConfigProto(intra_op_parallelism_threads=2, inter_op_parallelism_threads=1)
    generator = np.random.default_rng(52)
    cases = [("random", generator.random((1, 256, 256, 3), dtype=np.float32))]
    for path in args.image:
        with Image.open(path) as image:
            sample = image.convert("RGB").resize((256, 256), Image.Resampling.BILINEAR)
            cases.append((path.name, np.asarray(sample, dtype=np.float32)[None] / 255))

    guide_ref = next(n for n in meta.collection_def["guide"].node_list.value if n.startswith(PREFIX))
    guide_input = nodes[PREFIX + "guide/ccm/Reshape"].input[0]
    # Only the static spatial shape constants change when running the original pixel guide at 256x256.
    guide_graph = frozen_branch(nodes, reader, guide_ref, guide_input, (1, 256, 256, 3), {
        PREFIX + "guide/ccm/Reshape/shape": np.array([-1, 3], np.int32),
        PREFIX + "guide/ccm/Shape": np.array([1, 256, 256, 3], np.int32),
    })
    with tf.compat.v1.Session(graph=graph, config=config) as source, tf.compat.v1.Session(graph=guide_graph, config=config) as refs:
        for name, rgb in cases:
            original_grid = source.run(coefficient_ref, {"input:0": rgb})
            expected = flatten_grid(original_grid)
            actual = runtime.run(["coefficients"], {"input": rgb})[0]
            np.testing.assert_allclose(expected, actual, atol=2e-5, rtol=5e-5)
            original_guide = refs.run(guide_ref, {"input:0": rgb})[0]
            mapped_guide = evaluate_guide(rgb[0], guide)
            np.testing.assert_allclose(original_guide, mapped_guide, atol=3e-5, rtol=5e-5)
            pixels = render(rgb[0], actual[0], guide)
            quantized = render(rgb[0], actual[0], guide, fp16=True)
            print(f"{name}: coefficient max abs error {np.max(np.abs(expected - actual)):.8f}, "
                  f"guide {np.max(np.abs(original_guide - mapped_guide)):.8f}, "
                  f"FP16 atlas {np.max(np.abs(pixels - quantized)):.8f}")


if __name__ == "__main__":
    main()
