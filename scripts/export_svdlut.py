#!/usr/bin/env python3
"""Export the official FiveK sRGB SVDLUT coefficient network for local validation."""
import argparse
import ctypes
import subprocess
import tempfile
from pathlib import Path
import sys
import types

import numpy as np
import onnx
import onnxruntime as ort
from PIL import Image
import torch
from torch import nn

GRID = 17
LUT = 33


def load_upstream(checkout, checkpoint):
    sys.path.insert(0, str(checkout))
    # The original model's coefficient generators do not require the CUDA extension.
    def unavailable(*args):
        raise RuntimeError("The coefficient exporter does not render full-resolution pixels")

    extension = types.ModuleType("cpp_ext_interface")
    extension.bilinear_2Dslicing_lut_transform = unavailable
    sys.modules["cpp_ext_interface"] = extension
    from models import SVDLUT

    model = SVDLUT(lut_n_vertices=LUT, lut_n_ranks=8, grid_n_ranks=8)
    model.load_state_dict(torch.load(checkpoint, map_location="cpu", weights_only=True), strict=True)
    return model.eval()


class Coefficients(nn.Module):
    def __init__(self, model):
        super().__init__()
        self.model = model

    def forward(self, image):
        feature = self.model.backbone(image)
        generator = self.model.gen_2d_lut
        rank = generator.n_singlar
        factors = generator.basis_luts_bank(generator.weights_generator(feature)).reshape(9, generator.n_svd)
        u, singular, vt = torch.split(factors, (LUT * rank, rank, LUT * rank), dim=1)
        # U @ diag(S) scales the columns of U. ONNX needs no diagonal-matrix operator.
        luts = ((u.reshape(9, LUT, rank) * singular[:, None, :]) @ vt.reshape(9, rank, LUT)).reshape(1, 3, 3, LUT, LUT)
        lut_weights, lut_bias = self.model.gen_2d_lut_weight_bias(feature)
        grids, _ = self.model.gen_2d_bilateral(feature)
        grid_weights, grid_bias = self.model.gen_2d_grid_weight_bias(feature)

        # Linear weight folding preserves the sum after interpolation, including boundary cells.
        grids = grids.reshape(1, 3, 2, 3, GRID, GRID)
        grids = (grids * grid_weights.reshape(1, 3, 2, 3, 1, 1)).sum(2)
        grids = nn.functional.pad(grids, (0, LUT - GRID))
        luts = luts * lut_weights.reshape(1, 3, 3, 1, 1)
        bias = grid_bias.reshape(1, 3, 2).sum(2) + lut_bias.reshape(1, 3)

        # Memory layout is plane, y, x, output RGB.
        grids = grids.permute(0, 2, 3, 4, 1).reshape(1, -1)
        luts = luts.permute(0, 2, 3, 4, 1).reshape(1, -1)
        return torch.cat((grids, luts, bias), dim=1)


def load_rgb(path):
    with Image.open(path) as image:
        rgb = np.asarray(image.convert("RGB"), dtype=np.float32) / 255
    return rgb


def sample_plane(plane, x, y):
    edge = plane.shape[0]
    u = np.minimum(np.floor(x * (edge - 1)).astype(np.int32), edge - 2)
    v = np.minimum(np.floor(y * (edge - 1)).astype(np.int32), edge - 2)
    a = (x * (edge - 1) - u).astype(np.float32)[..., None]
    b = (y * (edge - 1) - v).astype(np.float32)[..., None]
    return (plane[v, u] * (1 - a) + plane[v, u + 1] * a) * (1 - b) + (
        plane[v + 1, u] * (1 - a) + plane[v + 1, u + 1] * a
    ) * b


def render(rgb, coefficients, fp16=False):
    """Host implementation of the app's atlas sampling in encoded sRGB."""
    atlas = coefficients[:-3].reshape(3 * (GRID + LUT), LUT, 3)
    if fp16:
        atlas = atlas.astype(np.float16).astype(np.float32)
    height, width = rgb.shape[:2]
    x, y = np.meshgrid(np.linspace(0, 1, width, dtype=np.float32), np.linspace(0, 1, height, dtype=np.float32))
    result = sample_plane(atlas[:GRID, :GRID], x, y) + coefficients[-3:]
    for channel in range(3):
        value = rgb[..., channel]
        result[..., channel] += sample_plane(atlas[GRID:2 * GRID, :GRID], x, value)[..., channel]
        result[..., channel] += sample_plane(atlas[2 * GRID:3 * GRID, :GRID], y, value)[..., channel]
    for plane, (first, second) in enumerate(((0, 1), (0, 2), (1, 2))):
        row = 3 * GRID + plane * LUT
        result += sample_plane(atlas[row:row + LUT], rgb[..., first], rgb[..., second])
    return np.clip(result, 0, 1)


def build_reference(checkout, output, floating_coordinates):
    directory = checkout / "kernel_code/bilateral_slicing_LUTTransform/src"
    original = (directory / "trilinear2D_slice_LUTTransform_cpu.cpp").read_text()
    kernel = original[original.index("template <typename scalar_t>"):
                      original.index("void TriLinearCPU2DSliceAndLUTTransformForwardLaucher")]
    if floating_coordinates:
        kernel = kernel.replace("x_ / (width - 1)", "static_cast<scalar_t>(x_) / (width - 1)")
        kernel = kernel.replace("y_ / (height - 1)", "static_cast<scalar_t>(y_) / (height - 1)")
    name = "fractional" if floating_coordinates else "stock"
    source = output / (name + ".cpp")
    target = output / (name + ".so")
    source.write_text("#include <cmath>\n#include <cstdint>\nusing std::floor;\n" + kernel + """
extern "C" void apply(const float *grid, const float *image, const float *gridWeights,
                      const float *gridBias, const float *lut, const float *lutWeights,
                      const float *lutBias, float *result, int width, int height) {
    TriLinearCPU2DSliceAndLUTTransformForward<float>(
        width * height, grid, image, gridWeights, gridBias, lut, lutWeights, lutBias, result,
        17, 17 * 17, 1.0f / 16, 33, 33 * 33, 1.0f / 32, width, height, 3, 2);
}
""")
    subprocess.run(["c++", "-O2", "-shared", "-fPIC", str(source), "-o", str(target)], check=True)
    apply = ctypes.CDLL(str(target)).apply
    array = np.ctypeslib.ndpointer(dtype=np.float32, flags="C_CONTIGUOUS")
    apply.argtypes = [array] * 8 + [ctypes.c_int, ctypes.c_int]
    apply.restype = None
    return apply


def reference_pixels(model, full, kernel):
    features = model.backbone(full)
    luts, _ = model.gen_2d_lut(features)
    lut_weights, lut_bias = model.gen_2d_lut_weight_bias(features)
    grids, _ = model.gen_2d_bilateral(features)
    grid_weights, grid_bias = model.gen_2d_grid_weight_bias(features)
    result = np.empty(full.shape, np.float32)
    arrays = (grids, full, grid_weights, grid_bias, luts, lut_weights, lut_bias)
    kernel(*(tensor.contiguous().numpy() for tensor in arrays), result, full.shape[3], full.shape[2])
    return np.clip(result[0].transpose(1, 2, 0), 0, 1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--upstream", type=Path, required=True)
    parser.add_argument("--checkpoint", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--image", type=Path, action="append", default=[])
    parser.add_argument("--reference-kernel", action="store_true", help="Compile and compare the stock and fractional-coordinate upstream CPU kernels")
    args = parser.parse_args()
    if args.reference_kernel and not args.image:
        parser.error("--reference-kernel requires at least one --image")
    args.output.mkdir(parents=True, exist_ok=True)
    model = load_upstream(args.upstream.resolve(), args.checkpoint)
    with tempfile.TemporaryDirectory() as reference_dir:
        kernels = [build_reference(args.upstream, Path(reference_dir), fixed) for fixed in (True, False)] \
            if args.reference_kernel else []
        export_and_verify(model, args, kernels)


def export_and_verify(model, args, kernels):
    torch.set_num_threads(2)
    exporter = Coefficients(model).eval()
    random = torch.from_numpy(np.random.default_rng(52).random((1, 3, 256, 256), dtype=np.float32))
    destination = args.output / "svdlut.onnx"
    with torch.inference_mode():
        torch.onnx.export(
            exporter, random, destination, input_names=["input"], output_names=["coefficients"],
            opset_version=17, dynamo=False,
        )
        onnx.checker.check_model(str(destination))
        options = ort.SessionOptions()
        options.intra_op_num_threads = 2
        session = ort.InferenceSession(str(destination), sess_options=options, providers=["CPUExecutionProvider"])
        cases = [(random, "random", None)]
        for path in args.image:
            rgb = load_rgb(path)
            full = torch.from_numpy(rgb.transpose(2, 0, 1).copy()[None])
            reduced = nn.functional.interpolate(full, size=(256, 256), mode="bilinear", align_corners=False)
            cases.append((reduced, path.name, full))
        for tensor, name, full in cases:
            expected = exporter(tensor).numpy()
            actual = session.run(["coefficients"], {"input": tensor.numpy()})[0]
            np.testing.assert_allclose(expected, actual, atol=2e-5, rtol=5e-5)
            print(f"{name}: coefficient max abs error {np.max(np.abs(expected - actual)):.8f}")
            if kernels and full is not None:
                expected_pixels = reference_pixels(model, full, kernels[0])
                stock_pixels = reference_pixels(model, full, kernels[1])
                rgb = full[0].movedim(0, -1).numpy()
                pixels = render(rgb, actual[0])
                np.testing.assert_allclose(expected_pixels, pixels, atol=3e-5, rtol=5e-5)
                quantized = render(rgb, actual[0], fp16=True)
                print(f"{name}: RGB max abs error {np.max(np.abs(expected_pixels - pixels)):.8f}, "
                      f"FP16 atlas {np.max(np.abs(expected_pixels - quantized)):.8f}, "
                      f"stock integer-coordinate delta {np.mean(np.abs(expected_pixels - stock_pixels)):.8f} mean")


if __name__ == "__main__":
    main()
