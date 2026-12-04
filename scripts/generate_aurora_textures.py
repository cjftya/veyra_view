"""Build the two Veyra View texture atlases with NumPy and Pillow."""
from pathlib import Path

import numpy as np
from PIL import Image


WIDTH, HEIGHT, VARIANTS = 128, 72, 6
ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / "app/src/main/res/drawable-nodpi"
X, Y = np.meshgrid(np.linspace(0, 1, WIDTH), np.linspace(0, 1, HEIGHT))
PALETTE = np.array([
    [77, 133, 190],
    [112, 88, 177],
    [52, 137, 147],
    [88, 107, 183],
    [124, 105, 164],
    [65, 117, 172],
])


def smooth(x):
    x = np.clip(x, 0, 1)
    return x * x * (3 - 2 * x)


def noise(rng, columns, rows):
    grid = rng.random((rows, columns))
    gx, gy = X * (columns - 1), Y * (rows - 1)
    ix = np.minimum(gx.astype(int), columns - 2)
    iy = np.minimum(gy.astype(int), rows - 2)
    fx, fy = smooth(gx - ix), smooth(gy - iy)
    low = grid[iy, ix] * (1 - fx) + grid[iy, ix + 1] * fx
    high = grid[iy + 1, ix] * (1 - fx) + grid[iy + 1, ix + 1] * fx
    return low * (1 - fy) + high * fy


def texture(rng, index, aurora):
    broad = noise(rng, 5, 4)
    fine = noise(rng, 9, 6)
    veil = 0.72 * broad + 0.28 * fine
    x_envelope = smooth(np.minimum(X, 1 - X) / 0.23)
    y_envelope = smooth(np.minimum(Y, 1 - Y) / 0.28)

    if aurora:
        knots = np.r_[0, np.sort(rng.uniform(0.09, 0.92, 4)), 1]
        ridge = np.interp(X, knots, rng.uniform(0.25, 0.77, len(knots)))
        ridge += (broad - 0.5) * 0.20
        thickness = 0.072 + 0.095 * fine
        light = np.exp(-0.5 * ((Y - ridge) / thickness) ** 2)
        cloud = np.exp(-0.5 * ((Y - ridge) / (thickness * 2.25)) ** 2)
        alpha = (light * 0.47 + cloud * 0.23) * (0.32 + 0.68 * veil)
    else:
        drift = 0.45 + (broad - 0.5) * 0.62
        cloud = np.exp(-0.5 * ((Y - drift) / (0.19 + 0.13 * fine)) ** 2)
        alpha = cloud * (0.12 + 0.29 * veil)

    blend = np.clip(0.13 + 0.73 * noise(rng, 4, 3), 0, 1)[..., None]
    first, second = PALETTE[index], PALETTE[(index + (2 if aurora else 3)) % VARIANTS]
    rgb = first * (1 - blend) + second * blend
    rgba = np.concatenate((rgb, (255 * alpha * x_envelope * y_envelope)[..., None]), axis=2)
    return Image.fromarray(np.rint(rgba).astype(np.uint8))


def main():
    OUTPUT.mkdir(parents=True, exist_ok=True)
    for seed, name, aurora in [(63790, "gallery_aurora_fog", False), (91843, "gallery_aurora_light", True)]:
        rng = np.random.default_rng(seed)
        atlas = Image.new("RGBA", (WIDTH * VARIANTS, HEIGHT))
        for index in range(VARIANTS):
            atlas.paste(texture(rng, index, aurora), (index * WIDTH, 0))
        atlas.save(OUTPUT / f"{name}.png", optimize=True)


if __name__ == "__main__":
    main()
