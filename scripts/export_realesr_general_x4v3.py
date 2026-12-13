"""Export a Quality Enhancement diagnostic model from the official Real-ESRGAN General x4v3 checkpoints."""

import argparse
import hashlib
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
import torch

ARCH = "7419a75e789ca09295266563d74a6d7c08d6c24502af6b0a919b1811d0a0be59"
GENERAL = "8dc7edb9ac80ccdc30c3a5dca6616509367f05fbc184ad95b731f05bece96292"
WEAK = "1641f8c4464b9f097c9fdda5589273713f67cf59f3d909e0bd688f0cee269dca"


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def verify(path, expected):
    if sha256(path) != expected:
        raise ValueError(f"SHA-256 mismatch: {path}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("architecture", type=Path, help="Pinned upstream srvgg_arch.py")
    parser.add_argument("general", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--weak", type=Path)
    parser.add_argument("--strength", type=float, default=1)
    parser.add_argument("--edge", type=int, choices=(64, 128, 192, 256), default=128)
    parser.add_argument("--fp16-output", type=Path, help="Compare FP16 internals with FP32 input/output")
    args = parser.parse_args()
    if not 0 <= args.strength <= 1 or (args.strength != 1 and args.weak is None):
        parser.error("strength must be in [0,1] and values below 1 require --weak")

    verify(args.architecture, ARCH)
    verify(args.general, GENERAL)
    # Only the verified architecture is needed. Remove BasicSR's training registry hook.
    source = args.architecture.read_text().replace("from basicsr.utils.registry import ARCH_REGISTRY\n", "")
    source = source.replace("@ARCH_REGISTRY.register()\n", "")
    upstream = {}
    exec(compile(source, str(args.architecture), "exec"), upstream)
    torch.set_num_threads(1)
    model = upstream["SRVGGNetCompact"](
        num_in_ch=3, num_out_ch=3, num_feat=64, num_conv=32, upscale=4, act_type="prelu"
    ).eval()
    weights = torch.load(args.general, map_location="cpu", weights_only=True)["params"]
    if args.strength != 1:
        verify(args.weak, WEAK)
        weak = torch.load(args.weak, map_location="cpu", weights_only=True)["params"]
        if weights.keys() != weak.keys():
            raise ValueError("upstream checkpoints have different parameter keys")
        weights = {
            key: args.strength * value + (1 - args.strength) * weak[key]
            for key, value in weights.items()
        }
    model.load_state_dict(weights)

    shape = (1, 3, args.edge, args.edge)
    rng = np.random.default_rng(46)
    example = rng.random(shape, dtype=np.float32)
    dark = rng.random(shape, dtype=np.float32) * 0.07
    ramp = np.linspace(0, 1, args.edge, dtype=np.float32)
    fixtures = (example, dark, np.broadcast_to(ramp, shape).copy())
    with torch.inference_mode():
        torch.onnx.export(
            model, (torch.from_numpy(example),), str(args.output),
            input_names=["image"], output_names=["upscaled_image"],
            opset_version=17, dynamo=False, external_data=False,
        )

    candidates = [(args.output, 0, 0.00025)]
    if args.fp16_output is not None:
        from onnxconverter_common import float16

        graph = float16.convert_float_to_float16(onnx.load(args.output), keep_io_types=True)
        graph = onnx.shape_inference.infer_shapes(graph)
        # The converter can append input casts after their users. Sort before ONNX validation.
        available = {value.name for value in graph.graph.input}
        available.update(value.name for value in graph.graph.initializer)
        pending = list(graph.graph.node)
        ordered = []
        while pending:
            ready = []
            blocked = []
            for node in pending:
                (ready if all(not name or name in available for name in node.input) else blocked).append(node)
            if not ready:
                raise ValueError("FP16 graph has unresolved inputs")
            for node in ready:
                available.update(node.output)
            ordered.extend(ready)
            pending = blocked
        del graph.graph.node[:]
        graph.graph.node.extend(ordered)
        onnx.save(graph, args.fp16_output)
        candidates.append((args.fp16_output, 0, 0.005))

    for path, rtol, atol in candidates:
        onnx.checker.check_model(path)
        options = ort.SessionOptions()
        options.intra_op_num_threads = options.inter_op_num_threads = 1
        session = ort.InferenceSession(str(path), options, providers=["CPUExecutionProvider"])
        assert session.get_inputs()[0].shape == list(shape)
        assert session.get_outputs()[0].shape == [1, 3, args.edge * 4, args.edge * 4]
        assert session.get_inputs()[0].type == session.get_outputs()[0].type == "tensor(float)"
        for pixels in fixtures:
            with torch.inference_mode():
                expected = model(torch.from_numpy(pixels)).numpy()
            actual, = session.run(None, {"image": pixels})
            np.testing.assert_allclose(actual, expected, rtol=rtol, atol=atol)
            print(f"{path.name} max_abs={np.max(np.abs(actual - expected)):.8g}")
        print(f"{path} bytes={path.stat().st_size} sha256={sha256(path)}")


if __name__ == "__main__":
    main()
