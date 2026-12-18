#!/usr/bin/env python3
"""Generate SCGKEG launcher artwork from GEKA's supplied icon.

The source artwork is retained for the tower/shield/Wi-Fi illustration.
Only its baked-in wordmark is replaced, programmatically, so the text is
exact: SCGKEG in grey and "by GEKA" in green starting under "EG".
"""

from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[1]
SOURCE = Path.home() / "workspace/user/media_library/image/57/5736cf388beaa449da50dbfeb7dac95e162bc9acfaa6713fc80f1e9c62cfd347.jpg"
ASSET_DIR = ROOT / "assets/icon"
MASTER = ASSET_DIR / "scgkeg-icon.png"
FOREGROUND = ASSET_DIR / "scgkeg-icon-foreground.png"
FONT_BLACK = "/usr/share/fonts/truetype/noto/NotoSansDisplay-Black.ttf"
FONT_BOLD = "/usr/share/fonts/truetype/noto/NotoSans-Black.ttf"
# Flowing italic serif for the smaller "by GEKA" signature line.
FONT_SCRIPT = "/usr/share/fonts/truetype/noto/NotoSerifDisplay-BoldItalic.ttf"
SIZE = 1024


def background() -> Image.Image:
    """Dark green/black radial-ish background matching the supplied art."""
    small = Image.new("RGB", (256, 256))
    px = small.load()
    for y in range(256):
        for x in range(256):
            dx = (x - 128) / 150
            dy = (y - 105) / 165
            glow = max(0.0, 1.0 - (dx * dx + dy * dy))
            edge = max(abs(x - 128), abs(y - 128)) / 128
            r = int(2 + 5 * glow + 2 * edge)
            g = int(18 + 58 * glow + 10 * (1 - edge))
            b = int(17 + 34 * glow + 8 * edge)
            px[x, y] = (r, g, b)
    return small.resize((SIZE, SIZE), Image.Resampling.BICUBIC).convert("RGBA")


def rounded_mask(size: tuple[int, int], radius: int) -> Image.Image:
    mask = Image.new("L", size, 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        (0, 0, size[0] - 1, size[1] - 1), radius=radius, fill=255
    )
    return mask


def tracked_width(draw: ImageDraw.ImageDraw, text: str, font: ImageFont.FreeTypeFont,
                  tracking: int) -> int:
    return sum(draw.textlength(ch, font=font) for ch in text) + tracking * (len(text) - 1)


def draw_tracked(draw: ImageDraw.ImageDraw, xy: tuple[int, int], text: str,
                 font: ImageFont.FreeTypeFont, fill: tuple[int, int, int, int],
                 tracking: int) -> None:
    x, y = xy
    for ch in text:
        draw.text((x, y), ch, font=font, fill=fill)
        x += draw.textlength(ch, font=font) + tracking


def build_master() -> Image.Image:
    if not SOURCE.exists():
        raise SystemExit(f"source icon missing: {SOURCE}")
    canvas = background()

    # Crop above the source's baked-in SCGKEG wordmark. This keeps the
    # exact tower, shield, padlock and glowing arcs GEKA supplied.
    # Feather the crop into the same dark field instead of framing it as
    # a separate panel, so illustration and wordmark read as one icon.
    source = Image.open(SOURCE).convert("RGB")
    artwork = source.crop((24, 16, 430, 347)).resize(
        (912, 743), Image.Resampling.LANCZOS
    ).convert("RGBA")
    art_x, art_y = (SIZE - artwork.width) // 2, -18
    feather = rounded_mask(artwork.size, 120).filter(
        ImageFilter.GaussianBlur(28)
    )
    # Fade the crop's last rows out completely; a hard bottom edge would
    # otherwise show as a horizontal seam above the wordmark.
    alpha = feather.load()
    for y in range(artwork.height):
        fade = 1.0
        if y > artwork.height - 130:
            fade = max(0.0, (artwork.height - y) / 130)
        for x in range(artwork.width):
            alpha[x, y] = int(alpha[x, y] * fade)
    canvas.paste(artwork, (art_x, art_y), feather)

    # Darken/fade the lower field behind the replacement wordmark. This
    # also hides the crop's bottom edge while preserving the shield.
    fade = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    fd = ImageDraw.Draw(fade)
    for y in range(590, SIZE):
        alpha = int(238 * min(1.0, (y - 590) / 175))
        fd.line((0, y, SIZE, y), fill=(1, 20, 18, alpha))
    canvas.alpha_composite(fade)

    draw = ImageDraw.Draw(canvas)
    word_font = ImageFont.truetype(FONT_BLACK, 112)
    by_font = ImageFont.truetype(FONT_SCRIPT, 38)
    tracking = 4
    word = "SCGKEG"
    word_w = tracked_width(draw, word, word_font, tracking)
    word_x = int((SIZE - word_w) / 2)
    word_y = 724

    # Subtle shadow keeps the grey wordmark legible on the dark field.
    draw_tracked(draw, (word_x + 3, word_y + 4), word, word_font,
                 (0, 0, 0, 165), tracking)
    draw_tracked(draw, (word_x, word_y), word, word_font,
                 (174, 184, 188, 255), tracking)

    # GEKA asked for a smaller, flowing "by GEKA" under the word,
    # starting from under EG: "by" lowercase, "GEKA" capital.
    eg_x = word_x + tracked_width(draw, "SCGK", word_font, tracking) + tracking
    by_y = 862
    draw.text((eg_x + 2, by_y + 2), "by GEKA", font=by_font, fill=(0, 0, 0, 150))
    draw.text((eg_x, by_y), "by GEKA", font=by_font, fill=(57, 231, 95, 255))
    return canvas


def adaptive_foreground(master: Image.Image) -> Image.Image:
    """Full artwork inside Android's adaptive-icon safe zone.

    The foreground canvas is 108dp and launchers may mask everything
    outside the central 72dp. Scaling the complete square artwork to
    68% keeps shield and both text lines visible under circle/squircle
    masks while the adaptive background supplies the dark field.
    """
    fg = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    inner = master.resize((696, 696), Image.Resampling.LANCZOS)
    fg.alpha_composite(inner, ((SIZE - 696) // 2, (SIZE - 696) // 2))
    return fg


def main() -> None:
    ASSET_DIR.mkdir(parents=True, exist_ok=True)
    master = build_master()
    master.save(MASTER, optimize=True)
    adaptive_foreground(master).save(FOREGROUND, optimize=True)

    # Legacy launcher densities (minSdk is 26, but these remain the
    # fallback/header bitmaps and the round-icon source on old launchers).
    densities = {
        "mdpi": 48,
        "hdpi": 72,
        "xhdpi": 96,
        "xxhdpi": 144,
        "xxxhdpi": 192,
    }
    for density, px in densities.items():
        out_dir = ROOT / f"app/src/main/res/mipmap-{density}"
        out_dir.mkdir(parents=True, exist_ok=True)
        icon = master.resize((px, px), Image.Resampling.LANCZOS)
        icon.save(out_dir / "ic_launcher.png", optimize=True)
        round_icon = Image.new("RGBA", (px, px), (0, 0, 0, 0))
        circle = Image.new("L", (px * 4, px * 4), 0)
        ImageDraw.Draw(circle).ellipse((0, 0, px * 4 - 1, px * 4 - 1), fill=255)
        round_icon.paste(icon, (0, 0), circle.resize((px, px), Image.Resampling.LANCZOS))
        round_icon.save(out_dir / "ic_launcher_round.png", optimize=True)

    # Adaptive foreground as a high-density PNG; the XML vector with the
    # same resource name is removed by the caller when this is adopted.
    fg_dir = ROOT / "app/src/main/res/drawable-xxxhdpi"
    fg_dir.mkdir(parents=True, exist_ok=True)
    adaptive_foreground(master).resize((432, 432), Image.Resampling.LANCZOS).save(
        fg_dir / "ic_launcher_foreground.png", optimize=True
    )
    print(MASTER)
    print(FOREGROUND)


if __name__ == "__main__":
    main()
