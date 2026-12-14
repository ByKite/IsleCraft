#!/usr/bin/env python3
"""
Regenerates Vibe Lab 2560x1440 landscape poster & 1024x1024 square cover poster
from V1.1.0 PICO Emulator 6.3.0 2K screenshots + app icon.
"""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

FONT_BOLD = r"C:\Windows\Fonts\msyhbd.ttc"
FONT_REG = r"C:\Windows\Fonts\msyh.ttc"


def load_font(path: str, size: int):
    return ImageFont.truetype(path, size)


def rounded_crop(
    img: Image.Image,
    target_w: int,
    target_h: int,
    radius: int = 24,
    border_color=(90, 145, 140, 220),
    crop_frac=None,
) -> Image.Image:
    if crop_frac is not None:
        iw, ih = img.size
        img = img.crop((int(iw * crop_frac[0]), int(ih * crop_frac[1]), int(iw * crop_frac[2]), int(ih * crop_frac[3])))
    src_w, src_h = img.size
    scale = max(target_w / src_w, target_h / src_h)
    nw, nh = int(src_w * scale + 0.5), int(src_h * scale + 0.5)
    resized = img.resize((nw, nh), Image.Resampling.LANCZOS)
    left = (nw - target_w) // 2
    top = (nh - target_h) // 2
    cropped = resized.crop((left, top, left + target_w, top + target_h)).convert("RGBA")

    mask = Image.new("L", (target_w, target_h), 0)
    md = ImageDraw.Draw(mask)
    md.rounded_rectangle((0, 0, target_w - 1, target_h - 1), radius=radius, fill=255)
    out = Image.new("RGBA", (target_w, target_h), (0, 0, 0, 0))
    out.paste(cropped, (0, 0), mask)

    draw = ImageDraw.Draw(out)
    draw.rounded_rectangle((1, 1, target_w - 2, target_h - 2), radius=radius, outline=border_color, width=3)
    return out


def draw_pill(draw: ImageDraw.ImageDraw, x: int, y: int, text: str, font, bg, border, fg, px=22, py=10):
    bbox = draw.textbbox((0, 0), text, font=font)
    tw, th = bbox[2] - bbox[0], bbox[3] - bbox[1]
    w, h = tw + px * 2, th + py * 2 + 4
    draw.rounded_rectangle((x, y, x + w, y + h), radius=h // 2, fill=bg, outline=border, width=2)
    draw.text((x + px, y + py - 2), text, font=font, fill=fg)
    return w, h


def make_gradient_bg(w: int, h: int) -> Image.Image:
    bg = Image.new("RGBA", (w, h))
    px = bg.load()
    for y in range(h):
        ty = y / max(1, h - 1)
        for x in range(w):
            tx = x / max(1, w - 1)
            r = int(13 + 12 * (1 - tx) + 8 * ty)
            g = int(26 + 22 * (1 - tx) + 6 * (1 - ty))
            b = int(32 + 24 * (1 - tx) + 10 * (1 - ty))
            px[x, y] = (r, g, b, 255)
    return bg


def build_landscape(assets: Path):
    w, h = 2560, 1440
    canvas = make_gradient_bg(w, h)
    draw = ImageDraw.Draw(canvas)

    # Icon + Title block
    icon = Image.open(assets / "icon_1024x1024.jpg").convert("RGBA")
    icon_card = rounded_crop(icon, 186, 186, radius=36, border_color=(212, 168, 92, 230))
    canvas.alpha_composite(icon_card, (96, 108))

    f_sub = load_font(FONT_BOLD, 30)
    f_title = load_font(FONT_BOLD, 92)
    f_tag = load_font(FONT_BOLD, 42)
    f_body = load_font(FONT_REG, 30)
    f_h3 = load_font(FONT_BOLD, 34)
    f_desc = load_font(FONT_REG, 26)
    f_pill = load_font(FONT_BOLD, 25)
    f_cap = load_font(FONT_BOLD, 26)

    draw.text((314, 122), "PICO Space Program 2026 · V1.1", font=f_sub, fill=(235, 190, 104, 255))
    draw.text((310, 174), "浮岛筑境", font=f_title, fill=(246, 243, 234, 255))
    draw.text((96, 336), "IsleCraft · 空间微缩园林造景沙盘", font=f_tag, fill=(84, 212, 186, 255))
    draw.text((96, 404), "在 PICO OS 6 共享空间轻点建桥筑阁，", font=f_body, fill=(190, 210, 212, 255))
    draw.text((96, 450), "纯离线 12 条三维东方语法实时演化浮空水乡。", font=f_body, fill=(190, 210, 212, 255))
    draw.line((96, 520, 868, 520), fill=(52, 84, 92, 220), width=2)

    bullets = [
        ("遇水成桥 · 临崖起亭", "10×10×6 立体网格、乌篷船水巷、2D 程序纹理与垂瀑"),
        ("零 GC 原生上传 · 3 窗协同", "RawMesh 脏桶合批、零视差空间直点与 L0–L5 真剖面"),
        ("江南四笔 · 5 浮岛 × 3 天光", "烟雨江南 / 云中悬阁 / 双桥水巷 / 碧海孤灯 / 素岩初境"),
        ("五声古韵 · 28 色开放导出", "实时五声音阶混响、全彩 OBJ+MTL 与 Binary STL"),
    ]
    by = 562
    for title, desc in bullets:
        draw.rounded_rectangle((96, by + 6, 108, by + 56), radius=4, fill=(84, 212, 186, 255))
        draw.text((130, by), title, font=f_h3, fill=(244, 240, 232, 255))
        draw.text((130, by + 48), desc, font=f_desc, fill=(162, 188, 192, 255))
        by += 148

    # Bottom badges
    px_cur = 96
    for text, border, fg in [
        ("Spatial SDK 6.3.4", (84, 212, 186, 220), (132, 228, 206, 255)),
        ("81 项单测 · 纯 Kotlin", (226, 178, 92, 220), (242, 204, 128, 255)),
        ("Apache-2.0 开源", (128, 168, 178, 220), (218, 232, 236, 255)),
    ]:
        bw, _ = draw_pill(draw, px_cur, 1228, text, f_pill, (20, 38, 44, 230), border, fg, px=24, py=12)
        px_cur += bw + 18

    # Right showcase collage (real V1.1 2K screenshots!)
    hero = Image.open(assets / "screenshot_02_jiangnan_night.jpg")
    sub1 = Image.open(assets / "screenshot_01_jiangnan_day.jpg")
    sub2 = Image.open(assets / "screenshot_05_cutaway_cloud_pavilions.jpg")

    hero_card = rounded_crop(hero, 1546, 868, radius=28, crop_frac=(0.05, 0.14, 0.91, 1.00))
    canvas.alpha_composite(hero_card, (926, 84))
    draw_pill(draw, 954, 110, "PICO Emulator 6.3.0 实景渲染 · 烟雨江南月夜灯火", f_cap, (18, 28, 34, 228), (230, 184, 96, 230), (248, 232, 190, 255), px=24, py=9)

    sub1_card = rounded_crop(sub1, 756, 376, radius=22, crop_frac=(0.24, 0.30, 0.72, 0.78))
    canvas.alpha_composite(sub1_card, (926, 982))
    draw_pill(draw, 948, 1296, "烟雨江南 · 白昼清朗与半透明水巷", f_cap, (18, 28, 34, 228), (84, 212, 186, 230), (234, 246, 244, 255), px=20, py=7)

    sub2_card = rounded_crop(sub2, 756, 376, radius=22, crop_frac=(0.24, 0.30, 0.72, 0.78))
    canvas.alpha_composite(sub2_card, (1716, 982))
    draw_pill(draw, 1738, 1296, "云中悬阁 · 真建筑剖面透视 L0–L2", f_cap, (18, 28, 34, 228), (230, 184, 96, 230), (248, 232, 190, 255), px=20, py=7)

    out_path = assets / "poster_2560x1440.jpg"
    canvas.convert("RGB").save(out_path, quality=92, optimize=True)
    print(f"Wrote {out_path} ({out_path.stat().st_size} bytes)")


def build_square(assets: Path):
    s = 1024
    canvas = make_gradient_bg(s, s)
    draw = ImageDraw.Draw(canvas)

    icon = Image.open(assets / "icon_1024x1024.jpg").convert("RGBA")
    icon_card = rounded_crop(icon, 112, 112, radius=24, border_color=(212, 168, 92, 230))
    canvas.alpha_composite(icon_card, (48, 44))

    f_sub = load_font(FONT_BOLD, 22)
    f_title = load_font(FONT_BOLD, 56)
    f_tag = load_font(FONT_BOLD, 24)
    f_cap = load_font(FONT_BOLD, 20)

    draw.text((184, 52), "PICO Space Program 2026 · V1.1", font=f_sub, fill=(235, 190, 104, 255))
    draw.text((182, 86), "浮岛筑境 · IsleCraft", font=f_title, fill=(246, 243, 234, 255))
    draw.text((48, 178), "纯 Kotlin 12 条东方三维语法 · 空间微缩园林造景沙盘", font=f_tag, fill=(84, 212, 186, 255))

    hero = Image.open(assets / "screenshot_06_zen_night.jpg")
    hero_card = rounded_crop(hero, 928, 522, radius=24, crop_frac=(0.24, 0.30, 0.74, 0.78))
    canvas.alpha_composite(hero_card, (48, 226))
    draw_pill(draw, 72, 248, "烟雨江南月夜 · 纯享立体舞台", f_cap, (18, 28, 34, 228), (230, 184, 96, 230), (248, 232, 190, 255), px=18, py=6)

    sub1 = Image.open(assets / "screenshot_01_jiangnan_day.jpg")
    sub2 = Image.open(assets / "screenshot_04_azure_isle_day.jpg")
    canvas.alpha_composite(rounded_crop(sub1, 452, 210, radius=18, crop_frac=(0.24, 0.30, 0.72, 0.78)), (48, 772))
    canvas.alpha_composite(rounded_crop(sub2, 452, 210, radius=18, crop_frac=(0.24, 0.30, 0.72, 0.78)), (524, 772))
    draw_pill(draw, 64, 932, "白昼水乡 · 遇水成桥", f_cap, (18, 28, 34, 228), (84, 212, 186, 230), (234, 246, 244, 255), px=14, py=5)
    draw_pill(draw, 540, 932, "碧海孤灯 · 三风貌实时切换", f_cap, (18, 28, 34, 228), (110, 188, 255, 230), (232, 244, 255, 255), px=14, py=5)

    out_path = assets / "poster_1024x1024.jpg"
    canvas.convert("RGB").save(out_path, quality=92, optimize=True)
    print(f"Wrote {out_path} ({out_path.stat().st_size} bytes)")


if __name__ == "__main__":
    root = Path(__file__).resolve().parent.parent
    assets = root / "vibelab_assets"
    build_landscape(assets)
    build_square(assets)
