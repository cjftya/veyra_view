"""Export and check Qualcomm's original QuickSRNet Large FP32 3× checkpoint.

Pass the checkpoint and pinned upstream model/ directory. See the Quality Enhancement report
for source URLs and hashes. This development tool never runs in the app.
"""

import argparse
import hashlib
import sys
from pathlib import Path

import numpy as np
import onnx
import onnxruntime
import torch


def optimizer_defaultdict(_factory):
    # The training optimizer is discarded. Its mapping needs no default factory.
    return {}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model_dir", type=Path)
    parser.add_argument("checkpoint", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    with args.checkpoint.open("rb") as stream:
        checksum = hashlib.file_digest(stream, "sha256").hexdigest()
    if checksum != "e732c4f72b47335cdc85c28da307fcb5adb96b24f3328a68efe53f52a3947879":
        parser.error("the checkpoint does not match Qualcomm's pinned 3× FP32 artifact")
    model_dir = args.model_dir.resolve()
    sys.path.insert(0, str(model_dir.parent))
    model_module = __import__(f"{model_dir.name}.models", fromlist=["QuickSRNetBase"])
    torch.set_num_threads(1)
    model = model_module.QuickSRNetBase(
        scaling_factor=3,
        num_channels=64,
        num_intermediate_layers=11,
        use_ito_connection=True,
    ).eval()
    # The official checkpoint includes an unused Adam training state.
    with torch.serialization.safe_globals([torch.optim.Adam, (optimizer_defaultdict, "collections.defaultdict"), dict]):
        weights = torch.load(args.checkpoint, map_location="cpu", weights_only=True)
    model.load_state_dict(weights["state_dict"])
    example = torch.zeros(1, 3, 128, 128)
    with torch.no_grad():
        torch.onnx.export(
            model,
            (example,),
            str(args.output),
            input_names=["image"],
            output_names=["upscaled_image"],
            opset_version=17,
            dynamo=False,
            external_data=False,
        )
    onnx.checker.check_model(args.output)
    options = onnxruntime.SessionOptions()
    options.intra_op_num_threads = 1
    options.inter_op_num_threads = 1
    options.enable_cpu_mem_arena = False
    options.enable_mem_pattern = False
    session = onnxruntime.InferenceSession(str(args.output), options, providers=["CPUExecutionProvider"])
    assert session.get_inputs()[0].shape == [1, 3, 128, 128]
    assert session.get_outputs()[0].shape == [1, 3, 384, 384]
    rng = np.random.default_rng(46)
    ramp = np.linspace(0, 1, 128, dtype=np.float32)
    fixtures = {
        "noise": rng.random((1, 3, 128, 128), dtype=np.float32),
        "ramp": np.broadcast_to(ramp, (1, 3, 128, 128)).copy(),
        "dark": np.full((1, 3, 128, 128), 0.03, dtype=np.float32),
    }
    for name, pixels in fixtures.items():
        with torch.no_grad():
            expected = model(torch.from_numpy(pixels)).numpy()
        actual, = session.run(None, {"image": pixels})
        np.testing.assert_allclose(actual, expected, rtol=1e-4, atol=2e-5)
        print(name, "max absolute error", float(np.max(np.abs(actual - expected))))
    for path in (args.checkpoint, args.output):
        with path.open("rb") as stream:
            print(path, path.stat().st_size, hashlib.file_digest(stream, "sha256").hexdigest())


if __name__ == "__main__":
    main()
