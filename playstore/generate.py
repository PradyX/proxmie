#!/usr/bin/env python3
"""Generate Proxmie Play Store artwork from real device captures.

Usage: python3 playstore/generate.py <captures-dir>
Captures are 1200x2010 phone PNGs; <captures-dir>/tablet7 and
<captures-dir>/tablet10 optionally hold 2048x1200 and 2560x1600 tablet
captures named after the artwork they produce.
"""
import os
import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont

# Brand palette (Product.md): brick, rose, blush, brand ink.
BRICK = (187, 58, 41)
ROSE = (204, 118, 143)
BLUSH = (219, 180, 200)
INK = (42, 23, 32)
CREAM = (255, 248, 247)

FONT = "/System/Library/Fonts/Avenir Next.ttc"
F_DEMI = 2
F_MEDIUM = 5
F_REGULAR = 7

W, H = 1080, 1920
S = 2  # supersample factor


def font(face, size, ss=S):
    return ImageFont.truetype(FONT, int(size * ss), index=face)


def vertical_gradient(size, top, bottom):
    img = Image.new("RGB", (1, size[1]))
    d = ImageDraw.Draw(img)
    for y in range(size[1]):
        t = y / max(1, size[1] - 1)
        d.point((0, y), tuple(round(a + (b - a) * t) for a, b in zip(top, bottom)))
    return img.resize(size, Image.BILINEAR)


def glow(size, cx, cy, rx, ry, color, alpha, blur):
    layer = Image.new("RGBA", size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.ellipse([cx - rx, cy - ry, cx + rx, cy + ry], fill=color + (alpha,))
    return layer.filter(ImageFilter.GaussianBlur(blur))


def brand_mark(draw, x, y, size, colors, alpha=255):
    """Three stacked bars: the Proxmie mark."""
    bar_h = size * 0.22
    gap = size * 0.11
    radius = bar_h / 2
    for i, colour in enumerate(colors):
        top = y + i * (bar_h + gap)
        draw.rounded_rectangle(
            [x, top, x + size, top + bar_h],
            radius=radius,
            fill=colour + (alpha,),
        )


def rounded_mask(size, radius, supersample=S):
    mask = Image.new("L", (size[0] * supersample, size[1] * supersample), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [0, 0, size[0] * supersample - 1, size[1] * supersample - 1],
        radius=radius * supersample,
        fill=255,
    )
    return mask.resize(size, Image.LANCZOS)


def phone(canvas, shot, box, frame_radius=66, bezel=13, dark=True, scale=None):
    """Composite a screenshot inside a device frame at box = (x, y, w, h), in design units."""
    scale = S if scale is None else scale
    x, y, w, h = [int(v * scale) for v in box]

    shadow = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(
        [x - 6 * scale, y + 22 * scale, x + w + 6 * scale, y + h + 30 * scale],
        radius=frame_radius * scale,
        fill=(0, 0, 0, 120),
    )
    canvas.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(34 * scale)))

    frame = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    fd = ImageDraw.Draw(frame)
    fd.rounded_rectangle(
        [x, y, x + w, y + h],
        radius=frame_radius * scale,
        fill=(21, 14, 18, 255) if dark else (250, 250, 250, 255),
    )
    # thin highlight along the top edge
    fd.rounded_rectangle(
        [x, y, x + w, y + h],
        radius=frame_radius * scale,
        outline=(255, 255, 255, 38),
        width=int(1.6 * scale),
    )
    canvas.alpha_composite(frame)

    inset = int(round(bezel * scale))
    screen_w = w - inset * 2
    screen_h = h - inset * 2
    scaled = shot.resize((screen_w, screen_h), Image.LANCZOS).convert("RGBA")
    scaled.putalpha(rounded_mask((screen_w, screen_h), frame_radius - bezel, 1))
    canvas.alpha_composite(scaled, (x + inset, y + inset))


def text_block(canvas, x, y, lines, face, size, leading, fill, tracking=0, ss=S):
    d = ImageDraw.Draw(canvas)
    f = font(face, size, ss)
    for i, line in enumerate(lines):
        cx = x * ss
        for ch in line:
            d.text((cx, (y + i * leading) * ss), ch, font=f, fill=fill)
            cx += f.getlength(ch) + tracking * ss
    return y + len(lines) * leading


def build_art(out_path, shot_path, theme, lines, sub, redactions=()):
    dark = theme == "dark"
    canvas = Image.new("RGBA", (W * S, H * S))
    if dark:
        base = vertical_gradient((W * S, H * S), (48, 26, 36), (22, 13, 18))
        title = CREAM
        sub_colour = (214, 178, 190)
        glow_colour = ROSE
        glow_alpha, glow_strength = 60, 1
        ring = (255, 255, 255, 16)
        mark_colours = (BRICK, CREAM, ROSE)
    else:
        base = vertical_gradient((W * S, H * S), (255, 252, 250), (251, 240, 235))
        title = INK
        sub_colour = (134, 106, 114)
        glow_colour = (255, 208, 194)
        glow_alpha, glow_strength = 78, 1
        ring = (187, 58, 41, 22)
        mark_colours = (BRICK, INK, ROSE)
    canvas.paste(base, (0, 0))

    canvas.alpha_composite(
        glow(canvas.size, 540 * S, 1330 * S, 600 * S, 660 * S, glow_colour, glow_alpha, 135 * S)
    )
    if dark:
        canvas.alpha_composite(
            glow(canvas.size, 150 * S, 180 * S, 420 * S, 320 * S, BRICK, 55, 160 * S)
        )

    rings = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    rd = ImageDraw.Draw(rings)
    for radius in (560, 660):
        rd.ellipse(
            [540 * S - radius * S, 1240 * S - radius * S, 540 * S + radius * S, 1240 * S + radius * S],
            outline=ring,
            width=int(1.5 * S),
        )
    canvas.alpha_composite(rings)

    mark = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    brand_mark(ImageDraw.Draw(mark), 92 * S, 104 * S, 40 * S, mark_colours)
    canvas.alpha_composite(mark)

    d = ImageDraw.Draw(canvas)
    label = "PROXMIE"
    lf = font(F_MEDIUM, 24)
    lx = 148 * S
    for ch in label:
        d.text((lx, 112 * S), ch, font=lf, fill=(title if dark else BRICK))
        lx += lf.getlength(ch) + 6.2 * S

    text_block(canvas, 92, 200, lines, F_DEMI, 84, 98, title, tracking=-1.2)
    sub_lines = sub if isinstance(sub, list) else [sub]
    text_block(canvas, 92, 200 + 98 * len(lines) + 34, sub_lines, F_REGULAR, 35, 49, sub_colour)

    shot = Image.open(shot_path).convert("RGB")
    for box in redactions:
        patch = shot.crop(box).filter(ImageFilter.GaussianBlur(20))
        shot.paste(patch, box)
    phone(canvas, shot, (159, 604, 762, 1277), dark=dark, scale=S)

    canvas = canvas.convert("RGB").resize((W, H), Image.LANCZOS)
    canvas.save(out_path, optimize=True)
    print("wrote", out_path)


def build_tablet_art(out_path, shot_path, theme, lines, sub, size, redactions=()):
    """Landscape tablet art: headline above, the tablet bleeding off the bottom."""
    Wt, Ht = size
    dark = theme == "dark"
    canvas = Image.new("RGBA", (Wt, Ht))
    if dark:
        base = vertical_gradient((Wt, Ht), (48, 26, 36), (22, 13, 18))
        title, sub_colour = CREAM, (214, 178, 190)
        glow_colour, glow_alpha = ROSE, 60
        ring = (255, 255, 255, 16)
        mark_colours = (BRICK, CREAM, ROSE)
    else:
        base = vertical_gradient((Wt, Ht), (255, 252, 250), (251, 240, 235))
        title, sub_colour = INK, (134, 106, 114)
        glow_colour, glow_alpha = (255, 208, 194), 78
        ring = (187, 58, 41, 22)
        mark_colours = (BRICK, INK, ROSE)
    canvas.paste(base, (0, 0))

    shot = Image.open(shot_path).convert("RGB")
    for box in redactions:
        patch = shot.crop(box).filter(ImageFilter.GaussianBlur(max(14, (box[3] - box[1]) // 2)))
        shot.paste(patch, box)
    aspect = shot.size[0] / shot.size[1]

    pad_x, pad_y = Wt * 0.048, Ht * 0.046
    head_size = Wt * 0.040
    head_lead = head_size * 1.14
    sub_size = Wt * 0.0168
    sub_lead = sub_size * 1.42
    head_top = pad_y + Ht * 0.085
    sub_lines = sub if isinstance(sub, list) else [sub]
    sub_top = head_top + head_lead * len(lines) + Ht * 0.026
    dev_top = sub_top + sub_lead * len(sub_lines) + Ht * 0.048

    avail = Ht * 1.012 - dev_top
    dev_w = min(avail * aspect, Wt * 0.93)
    dev_h = dev_w / aspect
    dev_x = (Wt - dev_w) / 2

    canvas.alpha_composite(
        glow(
            canvas.size,
            int(dev_x + dev_w / 2),
            int(dev_top + dev_h / 2),
            int(dev_w * 0.62),
            int(dev_h * 0.90),
            glow_colour,
            glow_alpha,
            int(dev_w * 0.14),
        )
    )
    if dark:
        canvas.alpha_composite(
            glow(canvas.size, int(pad_x), int(Ht * 0.16), int(Wt * 0.20), int(Ht * 0.24), BRICK, 55, int(Wt * 0.075))
        )

    rings = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    rd = ImageDraw.Draw(rings)
    cx, cy = dev_x + dev_w / 2, dev_top + dev_h * 0.55
    for radius in (dev_w * 0.66, dev_w * 0.74):
        rd.ellipse(
            [cx - radius, cy - radius * 0.72, cx + radius, cy + radius * 0.72],
            outline=ring,
            width=max(1, int(Wt * 0.0007)),
        )
    canvas.alpha_composite(rings)

    mark = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    mark_size = Wt * 0.024
    brand_mark(ImageDraw.Draw(mark), pad_x, pad_y, mark_size, mark_colours)
    canvas.alpha_composite(mark)

    d = ImageDraw.Draw(canvas)
    lf = font(F_MEDIUM, Wt * 0.0178, ss=1)
    lx = pad_x + mark_size * 1.42
    for ch in "PROXMIE":
        d.text((lx, pad_y + mark_size * 0.16), ch, font=lf, fill=(title if dark else BRICK))
        lx += lf.getlength(ch) + Wt * 0.0031

    text_block(canvas, pad_x, head_top, lines, F_DEMI, head_size, head_lead, title, tracking=-head_size * 0.014, ss=1)
    text_block(canvas, pad_x, sub_top, sub_lines, F_REGULAR, sub_size, sub_lead, sub_colour, ss=1)

    scale = 1.4
    box = (dev_x / scale, dev_top / scale, dev_w / scale, dev_h / scale)
    phone(
        canvas,
        shot,
        box,
        frame_radius=Wt * 0.020 / scale,
        bezel=Wt * 0.0062 / scale,
        dark=dark,
        scale=scale,
    )

    canvas.convert("RGB").save(out_path, optimize=True)
    print("wrote", out_path)


def build_icon(out_path, size=512):
    canvas = Image.new("RGB", (ss := size * 4, ss), CREAM)
    d = ImageDraw.Draw(canvas)
    u = ss / 108.0  # design grid units

    def bar(x0, x1, y0, y1, radius, colour):
        d.rounded_rectangle(
            [x0 * u, y0 * u, x1 * u, y1 * u], radius=radius * u, fill=colour
        )

    bar(21.917, 86.083, 21.0, 38.417, 5.958, BRICK)
    bar(21.0, 87.0, 45.292, 62.708, 5.958, INK)
    bar(21.917, 86.083, 69.583, 87.0, 5.958, ROSE)

    overlay = Image.new("RGBA", (ss, ss), (0, 0, 0, 0))
    od = ImageDraw.Draw(overlay)

    def dash(x0, x1, y0, y1, alpha):
        od.rounded_rectangle(
            [x0 * u, y0 * u, x1 * u, y1 * u], radius=1.833 * u, fill=CREAM + (alpha,)
        )

    dash(29.25, 49.417, 27.875, 31.542, 110)
    dash(29.25, 54.917, 52.167, 55.833, 72)
    dash(29.25, 49.417, 76.458, 80.125, 97)
    od.ellipse(
        [74.167 * u, 49.875 * u, 82.417 * u, 58.125 * u], fill=ROSE + (255,)
    )
    canvas = Image.alpha_composite(canvas.convert("RGBA"), overlay)
    canvas.convert("RGB").resize((size, size), Image.LANCZOS).save(out_path, optimize=True)
    print("wrote", out_path)


def build_feature(out_path, shot_path):
    fw, fh, fs = 1024, 500, 3
    canvas = vertical_gradient((fw * fs, fh * fs), (46, 25, 34), (24, 14, 19)).convert("RGBA")
    canvas.alpha_composite(glow(canvas.size, 220 * fs, 120 * fs, 430 * fs, 300 * fs, BRICK, 95, 150 * fs))
    canvas.alpha_composite(glow(canvas.size, 900 * fs, 420 * fs, 380 * fs, 320 * fs, ROSE, 55, 150 * fs))

    mark = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    brand_mark(ImageDraw.Draw(mark), 74 * fs, 96 * fs, 60 * fs, (BRICK, CREAM, ROSE))
    canvas.alpha_composite(mark)

    d = ImageDraw.Draw(canvas)
    f = font(F_DEMI, 84)
    d.text((74 * fs, 180 * fs), "Proxmie", font=f, fill=CREAM)
    tagline = "Your Proxmox home lab, in your pocket."
    tag_size = 30.0
    while font(F_REGULAR, tag_size).getlength(tagline) > 560 * fs and tag_size > 20:
        tag_size -= 0.5
    sf = font(F_REGULAR, tag_size)
    d.text((77 * fs, 288 * fs), tagline, font=sf, fill=(222, 189, 199))

    rule = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    ImageDraw.Draw(rule).rounded_rectangle(
        [77 * fs, 340 * fs, 237 * fs, 346 * fs], radius=3 * fs, fill=ROSE + (255,)
    )
    canvas.alpha_composite(rule)

    shot = Image.open(shot_path).convert("RGB")
    pf = font(F_MEDIUM, 26)
    d.text((77 * fs, 370 * fs), "Nodes · Guests · Console · Scripts", font=pf, fill=(190, 158, 168))

    # device peeking from the right edge
    pw = 378
    ph = round(pw * shot.size[1] / shot.size[0])
    px, py = 700, 92
    phone(canvas, shot, (px, py, pw, ph), frame_radius=38, bezel=8, dark=True, scale=fs)

    canvas.convert("RGB").resize((fw, fh), Image.LANCZOS).save(out_path, optimize=True)
    print("wrote", out_path)


def main():
    shots = sys.argv[1] if len(sys.argv) > 1 else "/tmp/raw"
    out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "screenshots")
    os.makedirs(out, exist_ok=True)

    art = [
        (
            "01-home.png",
            "home.png",
            "dark",
            ["Is my lab", "alright?"],
            ["Guests, load and nodes answered", "before you ask."],
        ),
        (
            "02-guests.png",
            "vms.png",
            "light",
            ["Every guest.", "One list."],
            ["Search, filter and act on any VM", "or LXC without the web UI."],
        ),
        (
            "03-metrics.png",
            "guest.png",
            "light",
            ["Know before", "you touch."],
            ["CPU, memory and uptime read", "straight from the node."],
        ),
        (
            "04-nodes.png",
            "nodedetail.png",
            "dark",
            ["Every node,", "accounted for."],
            ["Vitals, storage and uptime with", "the time they were read."],
        ),
        (
            "05-scripts.png",
            "s-slow.png",
            "light",
            ["Install a service", "in one tap."],
            ["Community Scripts, ready to run", "as an LXC or a VM."],
        ),
        (
            "06-connection.png",
            "settings.png",
            "dark",
            ["Straight to", "your server."],
            ["No account, no relay. Credentials", "stay on the device."],
            [(256, 706, 706, 764)],
        ),
    ]
    for entry in art:
        name, src, theme, lines, sub = entry[:5]
        redactions = entry[5] if len(entry) > 5 else ()
        build_art(os.path.join(out, name), os.path.join(shots, src), theme, lines, sub, redactions)

    # Tablet sets: <captures>/tablet7 and <captures>/tablet10 hold the same six
    # screens at 2048x1200 and 2560x1600, named like the artwork they produce.
    for src_dir, out_dir, size in (
        ("tablet7", "tablet-7", (2048, 1200)),
        ("tablet10", "tablet-10", (2560, 1600)),
    ):
        src_root = os.path.join(shots, src_dir)
        if not os.path.isdir(src_root):
            print("skip", src_dir, "(no captures)")
            continue
        dest = os.path.join(out, out_dir)
        os.makedirs(dest, exist_ok=True)
        for entry in art:
            name, _src, theme, lines, sub = entry[:5]
            redactions = ((588, 722, 1011, 765),) if name == "06-connection.png" else ()
            build_tablet_art(
                os.path.join(dest, name),
                os.path.join(src_root, name),
                theme,
                lines,
                sub,
                size,
                redactions,
            )

    build_icon(os.path.join(os.path.dirname(out), "icon-512.png"))
    build_feature(os.path.join(os.path.dirname(out), "feature-graphic-1024x500.png"), os.path.join(shots, "home.png"))


if __name__ == "__main__":
    main()
