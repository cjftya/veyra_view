"""Export the official Apache-2.0 Swin2SR x4 checkpoint at the app's fixed 64px tile size."""

import argparse
import hashlib
from pathlib import Path

import onnx
import torch
from onnxconverter_common import float16

from verify_smart_lens_ultra import load_original_model


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("upstream_code", type=Path)
    parser.add_argument("checkpoint", type=Path)
    parser.add_argument("fp32_reference", type=Path)
    parser.add_argument("fp16_output", type=Path)
    args = parser.parse_args()
    model = load_original_model(args.upstream_code, args.checkpoint)
    with torch.no_grad():
        torch.onnx.export(
            model,
            (torch.zeros(1, 3, 64, 64),),
            str(args.fp32_reference),
            input_names=["pixel_values"],
            output_names=["reconstruction"],
            opset_version=17,
            dynamo=False,
            external_data=False,
        )
    reference = onnx.load(args.fp32_reference)
    converted = float16.convert_float_to_float16(reference, keep_io_types=True)
    onnx.checker.check_model(converted)
    onnx.save(converted, args.fp16_output)
    with args.fp16_output.open("rb") as stream:
        print(args.fp16_output, args.fp16_output.stat().st_size, hashlib.file_digest(stream, "sha256").hexdigest())


if __name__ == "__main__":
    main()
