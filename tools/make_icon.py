"""生成应用图标：末影珍珠悬浮在 TNT 方块上方。

材质直接取自 Minecraft 26.1.2 客户端 jar：
  assets/minecraft/textures/block/tnt_top.png / tnt_side.png
  assets/minecraft/textures/item/ender_pearl.png
只保留 TNT 与末影珍珠两个要素，背景透明。
每个尺寸都按比例重新渲染（纹理用 NEAREST 映射），小图标才不会糊成一团。
"""

import io
import struct
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

OUT = Path(__file__).resolve().parent / "assets"
TEX = OUT / "tex"
BASE = 1024.0  # 归一化基准

SHADE_TOP = 1.00
SHADE_LEFT = 0.82
SHADE_RIGHT = 0.62


def load(name: str, reduce: int = 1) -> Image.Image:
    im = Image.open(TEX / name).convert("RGBA")
    assert im.size == (16, 16), f"{name} 不是 16x16"
    if reduce > 1:
        # 小图标先把纹理按均值降到 8x8，否则 16x16 的噪点在 32px 里会糊成脏块
        im = im.resize((16 // reduce, 16 // reduce), Image.BOX)
    return im


def face_layer(tex: Image.Image, p0, p1, p3, size: int, shade: float) -> Image.Image:
    """把 16x16 纹理映射到 (p0,p1,p3) 决定的平行四边形上，NEAREST 保持像素感。"""
    tw, th = tex.size
    ax, ay = p1[0] - p0[0], p1[1] - p0[1]
    bx, by = p3[0] - p0[0], p3[1] - p0[1]
    det = ax * by - bx * ay
    if abs(det) < 1e-9:
        return Image.new("RGBA", (size, size), (0, 0, 0, 0))
    m = (
        tw * by / det,
        -tw * bx / det,
        tw * (p0[1] * bx - p0[0] * by) / det,
        -th * ay / det,
        th * ax / det,
        th * (p0[0] * ay - p0[1] * ax) / det,
    )
    out = tex.transform((size, size), Image.AFFINE, m, resample=Image.NEAREST)
    if shade != 1.0:
        r, g, b, a = out.split()
        lut = [min(255, int(v * shade)) for v in range(256)]
        out = Image.merge("RGBA", (r.point(lut), g.point(lut), b.point(lut), a))
    return out


def build(size: int) -> Image.Image:
    k = size / BASE
    cx = size / 2.0
    half = 310 * k          # 顶面半宽
    drop = 280 * k          # 侧面高度
    apex_y = 330 * k
    cy = apex_y + half / 2  # 左右顶点 y（顶面菱形 2:1）

    apex = (cx, apex_y)
    right = (cx + half, cy)
    left = (cx - half, cy)
    bottom = (cx, cy + half / 2)

    reduce = 1
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    img.alpha_composite(face_layer(load("tnt_top.png", reduce), apex, right, left, size, SHADE_TOP))
    img.alpha_composite(
        face_layer(load("tnt_side.png", reduce), left, bottom, (cx - half, cy + drop), size, SHADE_LEFT)
    )
    img.alpha_composite(
        face_layer(load("tnt_side.png", reduce), bottom, right, (cx, cy + half / 2 + drop), size, SHADE_RIGHT)
    )

    # 轮廓，小尺寸也要有形状
    d = ImageDraw.Draw(img)
    ow = max(1, round(6 * k))
    outline = (44, 15, 11, 235)
    bl = (cx - half, cy + drop)
    bm = (cx, cy + half / 2 + drop)
    br = (cx + half, cy + drop)
    for a, b in ((left, apex), (apex, right), (left, bl), (bl, bm), (bm, br), (br, right), (bottom, bm)):
        d.line([a, b], fill=outline, width=ow)

    # 珍珠在顶面上的投影（只在较大的尺寸里画，小图会糊）
    if size >= 96:
        sh = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        sd = ImageDraw.Draw(sh)
        sd.ellipse(
            [cx - 104 * k, cy - 18 * k, cx + 104 * k, cy + 44 * k],
            fill=(18, 6, 5, 90),
        )
        img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(max(1, 16 * k))))

        glow = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        gd = ImageDraw.Draw(glow)
        gd.ellipse(
            [cx - 90 * k, 112 * k + 30 * k, cx + 90 * k, 112 * k + 210 * k],
            fill=(52, 200, 178, 46),
        )
        img.alpha_composite(glow.filter(ImageFilter.GaussianBlur(max(1, 24 * k))))

    # 末影珍珠
    psize = max(3, round(240 * k))
    pearl = load("ender_pearl.png").resize((psize, psize), Image.NEAREST)
    img.alpha_composite(pearl, (round(cx - psize / 2), round(112 * k)))
    return img


def bmp_payload(im: Image.Image) -> bytes:
    """32bpp bottom-up DIB + AND mask：老 Win32 图标 API 只认这种。"""
    w, h = im.size
    px = im.load()
    xor = bytearray()
    for y in range(h - 1, -1, -1):
        for x in range(w):
            r, g, b, a = px[x, y]
            xor += bytes((b, g, r, a))
    stride = ((w + 31) // 32) * 4
    and_mask = bytearray()
    for y in range(h - 1, -1, -1):
        row = bytearray(stride)
        for x in range(w):
            if px[x, y][3] == 0:
                row[x // 8] |= 0x80 >> (x % 8)
        and_mask += row
    header = struct.pack(
        "<IiiHHIIiiII", 40, w, h * 2, 1, 32, 0, len(xor) + len(and_mask), 0, 0, 0, 0
    )
    return header + bytes(xor) + bytes(and_mask)


def scaled(master: Image.Image, sz: int) -> Image.Image:
    im = master.resize((sz, sz), Image.LANCZOS)
    if sz <= 64:
        # 缩放后补一点锐度，不然 16x16 纹理的细节会把图标糊平
        im = im.filter(ImageFilter.UnsharpMask(radius=0.9, percent=80, threshold=1))
    return im


def write_ico(master: Image.Image, sizes, path: Path):
    blobs = []
    for sz in sizes:
        im = scaled(master, sz)
        if sz <= 64:
            blob = bmp_payload(im)
        else:
            buf = io.BytesIO()
            im.save(buf, format="PNG", optimize=True)
            blob = buf.getvalue()
        blobs.append((sz, blob))

    header = struct.pack("<HHH", 0, 1, len(blobs))
    offset = 6 + 16 * len(blobs)
    entries = b""
    data = b""
    for sz, blob in blobs:
        entries += struct.pack(
            "<BBBBHHII", sz if sz < 256 else 0, sz if sz < 256 else 0, 0, 0, 1, 32, len(blob), offset
        )
        offset += len(blob)
        data += blob
    path.write_bytes(header + entries + data)


if __name__ == "__main__":
    sizes = [16, 20, 24, 32, 40, 48, 64, 96, 128, 256]
    big = build(1024)
    big.save(OUT / "icon.png")
    big.resize((256, 256), Image.LANCZOS).save(OUT / "icon_256.png")
    write_ico(big, sizes, OUT / "icon.ico")
    (OUT / "icon_rgba.bin").write_bytes(big.resize((256, 256), Image.LANCZOS).tobytes())
    print("ok")
