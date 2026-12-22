"""Render Summit's actual shader strings on a Skia raster surface.

Run from any directory with skia-python, numpy and Pillow installed.
Pass an output PNG path for the side-by-side comparison.
"""

import argparse
import re
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw
import skia


ROOT = Path(__file__).resolve().parents[2]
PACKAGE = ROOT / "app/src/main/java/com/example/webedge"
SOURCE = (PACKAGE / "LiquidGlassBlurView.kt").read_text()
TOKEN = r'"""[\s\S]*?"""|(?:LiquidGlassBlurView\.)?\w+_AGSL'
DENSITY = 2.0
WIDTH, HEIGHT = 680, 480
CENTER = (WIDTH // 2, HEIGHT // 2)


def shader_source(name, kotlin):
    parts = dict(re.findall(rf"const val (\w+_AGSL) = ((?:{TOKEN})(?: \+ (?:{TOKEN}))*)", kotlin))

    def expand(key):
        return "".join(
            token[3:-3] if token.startswith('"""') else expand(token.rsplit(".", 1)[-1])
            for token in re.findall(TOKEN, parts[key])
        )

    return expand(name)


def effect(source):
    return skia.RuntimeEffect.MakeForShader(source)


def draw(shader, width=WIDTH, height=HEIGHT, precision=False, under=None):
    color_type = skia.kRGBA_F32_ColorType if precision else skia.kRGBA_8888_ColorType
    surface = skia.Surface.MakeRaster(skia.ImageInfo.Make(width, height, color_type, skia.kPremul_AlphaType))
    canvas = surface.getCanvas()
    if under is not None:
        canvas.drawPaint(skia.Paint(Shader=under))
    canvas.drawPaint(skia.Paint(Shader=shader))
    return surface.makeImageSnapshot().toarray(colorType=color_type)


def glass(program, backdrop, w, h, corner, warp=(0.0, 0.0), gain=1.0):
    builder = skia.RuntimeEffectBuilder(program)
    values = {
        "density": DENSITY,
        "viewSize": [w * DENSITY, h * DENSITY],
        "surfaceCenter": list(map(float, CENTER)),
        "corner": min(corner, w / 2, h / 2) * DENSITY,
        "contentScale": [1.0, 1.0],
        "clipContour": 1.0,
        "contourWarp": list(warp),
        "opticalGain": gain,
        "contentPass": 0.0,
    }
    for uniform in program.uniforms():
        builder.setUniform(uniform.name, values[uniform.name])
    if backdrop is not None:
        builder.setChild("backdrop", backdrop)
    return builder.makeShader()


def fixture():
    # Offset the diagonal lines and color boundaries slightly across the rows.
    # Both straight edges cross orange and blue alongside the same lines.
    return effect("""
half4 main(float2 p) {
    float split = smoothstep(313.0, 352.0, p.x + 0.09 * p.y);
    half3 orange = half3(0.88, 0.43, 0.16);
    half3 blue = half3(0.15, 0.48, 0.81);
    float stripe = abs(fract((p.x + 0.83 * p.y) / 29.0) - 0.5) * 29.0;
    half ink = half(1.0 - smoothstep(0.85, 1.9, stripe));
    return half4(mix(mix(orange, blue, half(split)), half3(0.13, 0.16, 0.20), ink), 1);
}
""").makeShader(skia.Data.MakeEmpty())


def verify_color_and_core(program, backdrop, shapes):
    raw = draw(backdrop)
    cx, cy = CENTER
    for label, (w, h, corner, warp, gain) in shapes:
        result = draw(glass(program, backdrop, w, h, corner, warp, gain), under=backdrop)
        core = np.s_[cy - 4:cy + 4, cx - 12:cx + 12, :3]
        assert np.array_equal(result[core], raw[core]), f"{label}: core changed"
    for w, h, corner in ((170, 46, 23), (290, 46, 23), (260, 194, 26)):
        result = draw(glass(program, backdrop, w, h, corner), under=backdrop)
        # Each crop is on the band and far from the other hue. Take the strongest
        # local hue to avoid using the dark line pixels as our color reference.
        for y in (cy - int(h) + 2, cy + int(h) - 3):
            for x, channel in ((cx - 84, 0), (cx + 84, 2)):
                patch = result[y:y+3, x:x+29, :3].astype(int)
                base = raw[y:y+3, x:x+29, :3].astype(int)
                assert (patch[:, :, channel] - patch[:, :, 2-channel]).max() >= (
                    base[:, :, channel] - base[:, :, 2-channel]
                ).max() + 4, (w, h, x, y)
    # Outer ends of pill and orb with a grayscale coordinate ramp also exercise
    # the sign of the normal on both arcs.
    ramp = effect("half4 main(float2 p) { return half4(half3(p.x / 1024.0), 1); }").makeShader(skia.Data.MakeEmpty())
    raw_x = draw(ramp, precision=True)
    for w, h in ((170, 46), (36, 36)):
        result = draw(glass(program, ramp, w, h, h / 2), precision=True, under=ramp)
        assert result[cy, cx - w + 3, 0] > raw_x[cy, cx - w + 3, 0]
        assert result[cy, cx + w - 4, 0] < raw_x[cy, cx + w - 4, 0]


def verify_geometry(source, program):
    band_program = effect(source[:source.index("half4 main(")] + """
half4 main(float2 p) {
    float band = glassBand(viewSize * 0.5);
    // Read displacement directly from the Seabed lens against a grayscale ramp.
    half4 shifted = shadeSurface(float2(256.0), float2(0.0, 1.0), band * 0.30, band);
    float peak = 256.0 - float(shifted.r) * 512.0;
    return half4(band / 64.0, peak / 64.0, 0.0, 1.0);
}
""")

    ramp = effect("half4 main(float2 p) { return half4(half3(p.y / 512.0), 1); }").makeShader(skia.Data.MakeEmpty())

    def band_peak(w, h):
        shader = glass(band_program, ramp, w, h, 26)
        return draw(shader, 1, 1, precision=True)[0, 0, :2] * 64.0 / DENSITY

    cases = (
        ("tiny orb", (18, 18), (1.8, 0.936)),
        ("orb", (36, 36), (3.6, 1.872)),
        ("pill", (170, 46), (4.6, 2.392)),
        ("long pill", (290, 46), (4.6, 2.392)),
        ("menu", (260, 194), (19.4, 3.8)),
        ("large menu", (320, 280), (28.0, 3.8)),
        ("tall menu", (280, 320), (28.0, 3.8)),
    )
    for label, (w, h), expected in cases:
        measured = band_peak(w, h)
        assert np.allclose(measured, expected, rtol=0, atol=0.002), (label, measured, expected)
        print(f"{label}: {measured[0]:.2f} dp band / {measured[1]:.3f} dp peak travel")
    sizes = np.linspace((46, 46), (320, 280), 469)
    opening = np.array([band_peak(w, h) for w, h in sizes])
    closing = np.array([band_peak(w, h) for w, h in reversed(sizes)])
    assert np.allclose(opening[:, 0], 0.10 * sizes.min(axis=1), rtol=0, atol=0.002)
    assert np.array_equal(opening, closing[::-1])
    steps = np.diff(opening[:, 0])
    assert np.allclose(steps, 0.05, rtol=0, atol=0.001)
    print(f"Open / close: {len(sizes)} sizes each way, max band step {steps.max():.3f} dp")

    # Sample depth through a straight edge and across the adjoining cap using
    # a vertical grayscale ramp. Grayscale is unchanged by the chroma adjustment.
    before = draw(ramp, precision=True)
    after = draw(glass(program, ramp, 170, 46, 23), precision=True, under=ramp)
    center_x, center_y = CENTER
    top = center_y - 46
    shift = (after[:, :, 0] - before[:, :, 0]) * 512
    top_samples = shift[top:top + 24, center_x]
    assert top_samples.max() <= 3.8 * DENSITY + 0.001
    assert np.all(np.diff(after[top:top + 24, center_x, 0]) > 0), "Sample position folds"
    core = np.arange(len(top_samples)) + 0.5 >= 0.10 * 46 * DENSITY
    assert np.all(top_samples[core] == 0)
    join = center_x + 170 - 46
    boundary = shift[top+2:top+12, join-2:join+3]
    join_step = np.abs(np.diff(boundary, axis=1)).max()
    assert join_step < 0.25, join_step
    print(f"Rendered pill: {top_samples.max() / DENSITY:.3f} dp measured travel; "
          f"largest one-pixel step around its straight-to-arc join: {join_step:.3f} px")


    # Test the actual fragment entry at the bottom of a menu larger than the
    # usual fixture. At density 2, a 280 dp side gives a 56 px band.
    large_ramp = effect("half4 main(float2 p) { return half4(half3(p.y / 1024.0), 1); }").makeShader(
        skia.Data.MakeEmpty()
    )
    large = draw(glass(program, large_ramp, 320, 280, 26), height=540, precision=True, under=large_ramp)
    raw = draw(large_ramp, height=540, precision=True)
    bottom = center_y + 280
    assert large[bottom - 54, center_x, 0] < raw[bottom - 54, center_x, 0]
    assert np.array_equal(large[bottom-65:bottom-56, center_x], raw[bottom-65:bottom-56, center_x])
    print("Rendered large menu: displacement near the inside of the 28 dp band; exact core match")


def save_comparison(programs, backdrop, shapes, path):
    panel_width = WIDTH + 28
    canvas = Image.new("RGB", (panel_width * 2, 1420), "#151d2a")
    draw_labels = ImageDraw.Draw(canvas)
    for x, label in ((14, "A   Summit baseline"), (panel_width + 14, "B   Seabed Glass")):
        draw_labels.text((x, 14), label, fill="white", font_size=22)
    y = 53
    for label, shape in shapes:
        h = shape[1]
        crop_height = min(HEIGHT, int(h * DENSITY) + 34)
        for column, program in enumerate(programs):
            pixels = draw(glass(program, backdrop, *shape), under=backdrop)
            top = (HEIGHT - crop_height) // 2
            canvas.paste(Image.fromarray(pixels[top:top + crop_height, :, :3]), (column * panel_width + 14, y+25))
        draw_labels.text((14, y+1), label, fill="white", font_size=16)
        y += crop_height + 44
    canvas.crop((0, 0, canvas.width, y)).save(path)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("output", type=Path)
    parser.add_argument("--baseline-source", type=Path, help="Optional original LiquidGlassBlurView.kt")
    args = parser.parse_args()
    old = effect(shader_source("REFRACTION_AGSL", SOURCE))
    new_source = shader_source("SEABED_REFRACTION_AGSL", SOURCE)
    new = effect(new_source)
    effect(shader_source("RAIL_FUSION_AGSL", SOURCE + (PACKAGE / "RailFusionShader.kt").read_text()))
    backdrop = fixture()
    shapes = [
        ("Pill 170 x 46 dp", (170, 46, 23, (0.0, 0.0), 1.0)),
        ("Long pill 290 x 46 dp", (290, 46, 23, (0.0, 0.0), 1.0)),
        ("Small orb 36 x 36 dp", (36, 36, 18, (0.0, 0.0), 1.0)),
        ("Menu mid-morph 114 x 86 dp", (114, 86, 24, (0.04, -0.07), 1.15)),
        ("Menu open 260 x 194 dp", (260, 194, 26, (0.0, 0.0), 1.0)),
    ]
    verify_color_and_core(new, backdrop, shapes)
    verify_geometry(new_source, new)
    if args.baseline_source:
        original = effect(shader_source("REFRACTION_AGSL", args.baseline_source.read_text()))
        for label, shape in shapes:
            assert np.array_equal(draw(glass(old, backdrop, *shape)), draw(glass(original, backdrop, *shape))), label
        print("Baseline parity: identical 8-bit pixels in all five cases")
    save_comparison((old, new), backdrop, shapes, args.output)
    print("PASS: both straight edges change with local hue, both ends refract inward, cores match the input")


if __name__ == "__main__":
    main()
