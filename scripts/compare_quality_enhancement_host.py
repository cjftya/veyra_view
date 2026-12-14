"""Host CPU comparison of fixed ONNX models on equal RGB inputs and output sizes."""

import argparse
import io
import json
from pathlib import Path
from statistics import median
from time import perf_counter

import numpy as np
import onnxruntime as ort
from PIL import Image, ImageDraw, ImageFilter

HALO = 16


def open_session(path, threads):
    options = ort.SessionOptions()
    options.intra_op_num_threads = threads
    options.inter_op_num_threads = 1
    options.enable_cpu_mem_arena = False
    options.enable_mem_pattern = False
    options.add_session_config_entry("session.intra_op.allow_spinning", "0")
    return ort.InferenceSession(str(path), options, providers=["CPUExecutionProvider"])


def restore(session, image, output_edge):
    model_input = session.get_inputs()[0]
    edge = model_input.shape[-1]
    scale = session.get_outputs()[0].shape[-1] // edge
    patch = edge - 2 * HALO
    height, width = image.shape[:2]
    padded = np.pad(image, ((HALO, edge), (HALO, edge), (0, 0)), mode="symmetric")
    result = np.empty((height * scale, width * scale, 3), dtype=np.uint8)
    times = []
    for y in range(0, height, patch):
        for x in range(0, width, patch):
            tile = padded[y:y + edge, x:x + edge].transpose(2, 0, 1)[None]
            planar = np.ascontiguousarray(tile, dtype=np.float32) / 255
            started = perf_counter()
            rgb, = session.run(None, {model_input.name: planar})
            times.append((perf_counter() - started) * 1000)
            h = min(patch, height - y) * scale
            w = min(patch, width - x) * scale
            offset = HALO * scale
            crop = rgb[0, :, offset:offset + h, offset:offset + w].transpose(1, 2, 0)
            result[y * scale:y * scale + h, x * scale:x * scale + w] = np.rint(crop.clip(0, 1) * 255)
    return Image.fromarray(result).resize((output_edge, output_edge), Image.Resampling.BICUBIC), times


def fixture(path, edge, degradation):
    photo = Image.open(path).convert("RGB")
    width, height = photo.size
    crop = min(width, height)
    ground_truth = photo.crop(((width - crop) // 2, (height - crop) // 2,
                               (width + crop) // 2, (height + crop) // 2))
    ground_truth = ground_truth.resize((edge * 4, edge * 4), Image.Resampling.LANCZOS)
    if degradation == "low_light":
        ground_truth = ground_truth.point(lambda value: round(value * 0.32))
    low = ground_truth.resize((edge, edge), Image.Resampling.BICUBIC)
    if degradation == "jpeg":
        encoded = io.BytesIO()
        low.filter(ImageFilter.GaussianBlur(0.7)).save(encoded, format="JPEG", quality=25)
        low = Image.open(encoded).convert("RGB")
    if degradation == "low_light":
        noise = np.random.default_rng(46).normal(0, 6, (edge, edge, 3))
        low = Image.fromarray(np.rint((np.asarray(low) + noise).clip(0, 255)).astype(np.uint8))
    return np.asarray(low), ground_truth


def psnr(output, target):
    difference = np.asarray(output, dtype=np.float64) - np.asarray(target, dtype=np.float64)
    mse = np.mean(difference ** 2)
    return float(10 * np.log10(255 ** 2 / mse)) if mse else None


def stats(values):
    return {"n": len(values), "median_ms": median(values), "p95_ms": float(np.percentile(values, 95))}


def benchmark(path, image, threads, warm_runs):
    cold, warm, init, tiles = [], [], [], []
    for _ in range(3):
        start = perf_counter()
        session = open_session(path, threads)
        init.append((perf_counter() - start) * 1000)
        _, tile_times = restore(session, image, image.shape[0] * 4)
        cold.append((perf_counter() - start) * 1000)
        if len(cold) < 3:
            del session
    for _ in range(warm_runs):
        start = perf_counter()
        _, tile_times = restore(session, image, image.shape[0] * 4)
        warm.append((perf_counter() - start) * 1000)
        tiles.extend(tile_times)
    return {"threads": threads, "tiles": len(tile_times), "session": stats(init),
            "cold": stats(cold), "warm": stats(warm), "warm_tile": stats(tiles)}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model", action="append", nargs=3, metavar=("LABEL", "ONNX", "THREADS"), required=True)
    parser.add_argument("--photo", type=Path, action="append", required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--edge", type=int, default=96)
    parser.add_argument("--bench-edge", type=int, action="append")
    parser.add_argument("--warm-runs", type=int, default=10)
    args = parser.parse_args()
    if args.edge < 1 or args.warm_runs < 1 or any(edge < 1 for edge in args.bench_edge or []):
        parser.error("edge and repetitions must be positive")
    args.out.mkdir(parents=True, exist_ok=True)
    models = [(label, Path(path), int(threads)) for label, path, threads in args.model]
    size = args.edge * 4
    rows = [(path, degradation) for path in args.photo for degradation in ("clean", "jpeg", "low_light")]
    grid = Image.new("RGB", (size * (2 + len(models)), (size + 28) * len(rows)), "#171717")
    draw = ImageDraw.Draw(grid)
    quality = {}
    sessions = [(label, open_session(path, threads)) for label, path, threads in models]
    for row, (photo, degradation) in enumerate(rows):
        low, target = fixture(photo, args.edge, degradation)
        key = f"{photo.stem}/{degradation}"
        base = Image.fromarray(low).resize((size, size), Image.Resampling.BICUBIC)
        outputs = [("input", base), ("ground truth", target)]
        outputs.extend((label, restore(session, low, size)[0]) for label, session in sessions)
        quality[key] = {label: psnr(output, target) for label, output in outputs if label != "ground truth"}
        for column, (label, output) in enumerate(outputs):
            x, y = column * size, row * (size + 28)
            draw.text((x + 8, y + 6), f"{key}   {label}", fill="white")
            grid.paste(output, (x, y + 28))
    del sessions
    grid.save(args.out / "quality-enhancement-comparison.jpg", quality=94, subsampling=0)
    latency = {
        edge: {label: benchmark(path, fixture(args.photo[0], edge, "jpeg")[0], threads, args.warm_runs)
               for label, path, threads in models}
        for edge in (args.bench_edge or [args.edge])
    }
    data = {"provider": "CPUExecutionProvider", "ort": ort.__version__, "psnr_rgb": quality,
            "latency_by_input_edge": latency}
    (args.out / "host-measurements.json").write_text(json.dumps(data, indent=2) + "\n")


if __name__ == "__main__":
    main()
