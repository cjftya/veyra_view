#!/usr/bin/env python3
"""Convert the pinned upstream paired sRGB model and check ONNX parity."""

import argparse
import ast
import hashlib
from pathlib import Path
from urllib.request import urlopen

import numpy as np
import onnx
import onnxruntime
import torch
from torch import nn

REVISION = "b491f6df64a588864739a157db271e5c848e1805"
UPSTREAM = f"https://raw.githubusercontent.com/HuiZeng/Image-Adaptive-3DLUT/{REVISION}"
CHECKPOINTS = {
    "classifier.pth": "bae9865395625ecae58cfe86147e521093bb1e29e7b2544e02adb238b8035021",
    "LUTs.pth": "c1bb2bc4b7239c1a7e96159f5923123ba796b1fceb0b8c3132b423ea825b821a",
}


def fetch(path, cache):
    target = cache / Path(path).name
    if not target.exists():
        with urlopen(f"{UPSTREAM}/{path}", timeout=45) as response:
            target.write_bytes(response.read())
    return target


def classifier_from_upstream(source):
    # The CNN needs neither torchvision nor the reference CUDA trilinear extension.
    definitions = [
        node for node in ast.parse(source).body
        if isinstance(node, (ast.FunctionDef, ast.ClassDef))
        and node.name in {"discriminator_block", "Classifier"}
    ]
    scope = {"nn": nn}
    exec(compile(ast.Module(body=definitions, type_ignores=[]), "upstream/models.py", "exec"), scope)
    return scope["Classifier"]().eval()


def verify_export(model, classifier_path, basis):
    options = onnxruntime.SessionOptions()
    options.intra_op_num_threads = 1
    session = onnxruntime.InferenceSession(str(classifier_path), options, providers=["CPUExecutionProvider"])
    random = np.random.default_rng(487)
    noise = random.integers(0, 256, size=(1, 3, 256, 256)).astype(np.float32) / 255
    mixed = noise.copy()
    mixed[:, :, :, :128] *= 0.24
    mixed[:, :, :, 128:] = 0.78 + 0.22 * mixed[:, :, :, 128:]
    images = [noise, noise * 0.18, mixed, np.full_like(noise, 0.5)]
    weight_errors, lut_errors, half_errors = [], [], []
    sample_colors = random.random((4096, 3), dtype=np.float32)
    coords = torch.from_numpy(sample_colors / 1.0001 * 2 - 1).reshape(1, 1, 1, -1, 3)
    for case, image in zip(("noise", "dark", "backlit", "flat"), images):
        with torch.no_grad():
            expected = model(torch.from_numpy(image)).numpy().ravel()
        actual = session.run(["weights"], {"image": image})[0].ravel()
        # CPU convolution and InstanceNorm reduction order can differ on flat inputs.
        np.testing.assert_allclose(actual, expected, atol=7e-4, rtol=1e-4, err_msg=case)
        reference = np.einsum("i,icbgr->cbgr", expected, basis)
        exported = np.einsum("i,icbgr->cbgr", actual, basis)
        fp16 = exported.astype(np.float16).astype(np.float32)

        def interpolate(lut):
            tensor = torch.from_numpy(lut[np.newaxis])
            return nn.functional.grid_sample(tensor, coords, align_corners=True).numpy().clip(0, 1)

        weight_errors.append(float(np.max(np.abs(actual - expected))))
        lut_errors.append(float(np.max(np.abs(exported - reference))))
        half_errors.append(float(np.max(np.abs(interpolate(fp16) - interpolate(reference)))))
    print(f"weight max abs error: {max(weight_errors):.8g}")
    print(f"fused LUT max abs error: {max(lut_errors):.8g}")
    print(f"FP16 trilinear max abs error: {max(half_errors):.8g}")
    assert max(half_errors) < 0.001


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, default=Path("app/build/lut-conversion"))
    parser.add_argument("--output", type=Path, default=Path("app/src/main/assets/adaptive_lut"))
    args = parser.parse_args()
    args.cache.mkdir(parents=True, exist_ok=True)
    args.output.mkdir(parents=True, exist_ok=True)
    torch.set_num_threads(1)

    checkpoints = {}
    for filename, sha256 in CHECKPOINTS.items():
        path = fetch(f"pretrained_models/sRGB/{filename}", args.cache)
        if hashlib.sha256(path.read_bytes()).hexdigest() != sha256:
            raise ValueError(f"Invalid checksum for {filename}")
        checkpoints[filename] = torch.load(path, map_location="cpu", weights_only=True)
    model = classifier_from_upstream(fetch("models.py", args.cache).read_text(encoding="utf-8"))
    model.load_state_dict(checkpoints["classifier.pth"])
    classifier_path = args.cache / "classifier.onnx"
    torch.onnx.export(
        model, torch.zeros(1, 3, 256, 256), classifier_path,
        input_names=["image"], output_names=["weights"], opset_version=17, dynamo=False,
    )
    onnx.checker.check_model(str(classifier_path))
    lut = checkpoints["LUTs.pth"]
    basis = np.stack([lut[str(i)]["LUT"].numpy() for i in range(3)])
    assert basis.shape == (3, 3, 33, 33, 33)
    verify_export(model, classifier_path, basis)
    (args.output / classifier_path.name).write_bytes(classifier_path.read_bytes())
    basis.astype("<f4").tofile(args.output / "basis.rgbf32")
    (args.output / "LICENSE").write_bytes(fetch("LICENSE", args.cache).read_bytes())


if __name__ == "__main__":
    main()
