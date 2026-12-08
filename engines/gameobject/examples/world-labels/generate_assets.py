#!/usr/bin/env python3
"""Draw the Beacon Watch standees. No input files or Python packages needed."""
from pathlib import Path
from struct import pack
from zlib import compress, crc32

ROOT = Path(__file__).with_name("assets")
INK = "#14253a"
SUIT = "#263d54"
GLASS = "#18414f"
GLINT = "#bdf5ea"


def png(path, rows):
    def chunk(tag, data):
        return pack(">I", len(data)) + tag + data + pack(">I", crc32(tag + data))

    path.write_bytes(
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", pack(">IIBBBBB", len(rows[0]) // 4, len(rows), 8, 6, 0, 0, 0))
        + chunk(b"IDAT", compress(b"".join(b"\0" + bytes(row) for row in rows)))
        + chunk(b"IEND", b"")
    )


def standee(name, cloth, light, gear):
    width, height = 48, 62
    rows = [bytearray(4 * width) for _ in range(height)]

    def rect(x, y, w, h, color):
        rgba = bytes.fromhex(color[1:]) + b"\xff"
        for row in rows[y:y + h]:
            row[4 * x:4 * (x + w)] = rgba * w

    def polygon(points, color):
        for y in range(height):
            yy = y + 0.5
            edges = zip(points, points[1:] + points[:1])
            crosses = sorted(
                x0 + (yy - y0) * (x1 - x0) / (y1 - y0)
                for ((x0, y0), (x1, y1)) in edges
                if min(y0, y1) <= yy < max(y0, y1)
            )
            for left, right in zip(crosses[::2], crosses[1::2]):
                for x in range(width):
                    if left <= x + 0.5 < right:
                        rect(x, y, 1, 1, color)

    # Legs and asymmetric boots.
    polygon([(11, 42), (36, 42), (37, 55), (41, 57), (41, 62), (26, 62),
             (24, 52), (22, 52), (21, 62), (6, 62), (6, 57), (10, 55)], INK)
    rect(13, 46, 8, 9, SUIT)
    rect(26, 46, 8, 10, SUIT)
    rect(8, 58, 11, 2, cloth)
    rect(28, 58, 11, 2, cloth)
    # Suit and gloves.
    polygon([(8, 27), (14, 23), (34, 23), (40, 28), (44, 42),
             (40, 48), (34, 44), (14, 44), (9, 48), (4, 43)], INK)
    polygon([(11, 29), (16, 26), (32, 26), (37, 30), (33, 43), (15, 43)], cloth)
    rect(8, 34, 5, 8, SUIT)
    rect(35, 34, 5, 8, SUIT)
    rect(16, 31, 16, 4, light)
    rect(18, 37, 12, 6, SUIT)
    rect(21, 39, 6, 2, GLINT)
    # Helmet shell and visor.
    polygon([(10, 11), (15, 5), (32, 5), (38, 10), (41, 19), (37, 27),
             (30, 30), (17, 29), (9, 24)], INK)
    polygon([(12, 12), (17, 8), (31, 8), (36, 12), (37, 20),
             (32, 26), (17, 26), (12, 22)], cloth)
    rect(17, 9, 14, 3, light)
    polygon([(13, 14), (35, 14), (36, 19), (31, 23), (15, 22)], GLASS)
    rect(17, 16, 10, 2, GLINT)
    rect(29, 18, 4, 2, light)
    if gear == "antenna":
        rect(32, 1, 3, 8, INK)
        rect(32, 0, 4, 3, light)
        rect(36, 14, 6, 8, INK)
        rect(38, 16, 3, 3, light)
    elif gear == "headset":
        rect(8, 14, 7, 10, INK)
        rect(9, 16, 4, 5, light)
        rect(12, 23, 10, 2, light)
    elif gear == "lamp":
        rect(21, 6, 9, 7, INK)
        rect(23, 8, 5, 3, GLINT)
        rect(36, 35, 10, 10, SUIT)
        rect(38, 37, 6, 2, light)
    elif gear == "medkit":
        rect(31, 35, 14, 12, INK)
        rect(33, 37, 10, 8, light)
        rect(37, 38, 2, 6, cloth)
        rect(35, 40, 6, 2, cloth)
    else:
        polygon([(8, 12), (15, 4), (31, 4), (43, 13), (41, 16), (7, 16)], INK)
        rect(15, 8, 18, 4, light)
    png(ROOT / f"{name}.png", rows)


ROOT.mkdir(exist_ok=True)
standee("scout", "#26a39d", "#72e3bf", "antenna")
standee("pilot", "#ce694b", "#ffab77", "headset")
standee("tech", "#b29a42", "#f0d66c", "lamp")
standee("medic", "#a15a83", "#ef9eb5", "medkit")
standee("ranger", "#507fb6", "#a5c9ec", "brim")
png(ROOT / "pixel.png", [b"\xff" * 4])
png(ROOT / "crop.png", [b"\xff\x00\x00\xff\x00\x00\xff\xff"])
