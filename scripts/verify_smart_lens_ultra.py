"""Check the pinned FP16 candidate and write a fixed 64 → 256 ONNX for validation."""

import argparse
import hashlib
import importlib.util
import time
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort


def session(path):
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    options.inter_op_num_threads = 1
    options.enable_cpu_mem_arena = False
    options.enable_mem_pattern = False
    options.log_severity_level = 3
    return ort.InferenceSession(str(path), options, providers=["CPUExecutionProvider"])


def load_original_model(source, checkpoint):
    import torch

    with checkpoint.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != (
            "2b7afb6ba8c076f7a4987001c142b7bc5f23bf229125775eee599faf5bf7c40e"
        ):
            raise ValueError("checkpoint does not match the upstream v0.0.1 Real-World x4 weights")
    torch.set_num_threads(1)
    spec = importlib.util.spec_from_file_location("upstream_swin2sr", source)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    model = module.Swin2SR(
        upscale=4, in_chans=3, img_size=64, window_size=8, img_range=1.0,
        depths=[6] * 6, embed_dim=180, num_heads=[6] * 6,
        mlp_ratio=2, upsampler="nearest+conv", resi_connection="1conv",
    ).eval()
    weights = torch.load(checkpoint, map_location="cpu", weights_only=True)
    model.load_state_dict(weights.get("params_ema", weights))
    return model


def original_predictions(source, checkpoint, fixtures):
    import torch

    model = load_original_model(source, checkpoint)
    with torch.no_grad():
        return {name: model(torch.from_numpy(pixels)).numpy() for name, pixels in fixtures.items()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fp16", type=Path)
    parser.add_argument("fp32", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--upstream", type=Path)
    parser.add_argument("--checkpoint", type=Path)
    args = parser.parse_args()
    if (args.upstream is None) != (args.checkpoint is None):
        parser.error("--upstream and --checkpoint must be provided together")
    with args.fp16.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != (
            "492b744c779e549212b5e10ab6eb0dacbb53566bc8b55cb608f47cbfcfd29d7d"
        ):
            parser.error("the FP16 candidate does not match the pinned Xenova revision")
    model = onnx.load(args.fp16)
    for tensor, edge in ((model.graph.input[0], 64), (model.graph.output[0], 256)):
        # The published graph reuses height and width symbols across 4× scaling.
        for dim, size in zip(tensor.type.tensor_type.shape.dim, (1, 3, edge, edge), strict=True):
            dim.dim_value = size
    onnx.checker.check_model(model)
    onnx.save(model, args.output)
    with args.output.open("rb") as stream:
        print(args.output, args.output.stat().st_size, hashlib.file_digest(stream, "sha256").hexdigest(), flush=True)

    rng = np.random.default_rng(46)
    ramp = np.linspace(0, 1, 64, dtype=np.float32)
    inputs = {
        "noise": rng.random((1, 3, 64, 64), dtype=np.float32),
        "ramp": np.broadcast_to(ramp, (1, 3, 64, 64)).copy(),
        "dark": np.full((1, 3, 64, 64), 0.03, dtype=np.float32),
        "color": np.broadcast_to(np.array([0.73, 0.42, 0.18], dtype=np.float32).reshape(1, 3, 1, 1), (1, 3, 64, 64)).copy(),
    }
    def evaluate(path):
        started = time.perf_counter()
        model_session = session(path)
        print(path, "init ms", round((time.perf_counter() - started) * 1000), flush=True)
        results = {}
        for name, pixels in inputs.items():
            started = time.perf_counter()
            prediction, = model_session.run(None, {"pixel_values": pixels})
            assert prediction.shape == (1, 3, 256, 256)
            assert np.isfinite(prediction).all()
            results[name] = prediction
            print(name, "tile ms", round((time.perf_counter() - started) * 1000), flush=True)
        return results

    reference = evaluate(args.fp32)
    candidate = evaluate(args.output)
    if args.upstream is not None:
        original = original_predictions(args.upstream, args.checkpoint, inputs)
        for name in inputs:
            np.testing.assert_allclose(reference[name], original[name], rtol=0.005, atol=0.004)
            print(name, "FP32 vs PyTorch MAE", float(np.abs(reference[name] - original[name]).mean()))
    for name in inputs:
        difference = candidate[name] - reference[name]
        mae = float(np.abs(difference).mean())
        bias = difference.mean((0, 2, 3))
        peak = float(np.abs(difference).max())
        print(name, "MAE", mae, "RGB bias", bias, "max error", peak)
        assert mae <= 0.01 and np.max(np.abs(bias)) <= 0.005 and peak <= 0.1


if __name__ == "__main__":
    main()
