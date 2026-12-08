#!/usr/bin/env python3
"""Generate the example's three boxes and two original 2x2 textures."""
import json
from math import cos, sin
from pathlib import Path
import struct
import zlib


def png(colors):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    raw = b"".join(b"\0" + bytes(sum(colors[i:i+2], ())) for i in (0, 2))
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 2, 2, 8, 2, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b""))


def padded(data, pad=b"\0"):
    return data + pad * (-len(data) % 4)


def main():
    assets = Path(__file__).parent / "assets"
    (assets / "textures").mkdir(parents=True, exist_ok=True)
    external = png([(247, 72, 53), (250, 209, 56), (133, 30, 33), (255, 134, 53)])
    embedded = png([(47, 236, 195), (62, 161, 245), (25, 88, 185), (128, 225, 251)])
    (assets / "textures" / "warm.png").write_bytes(external)

    # Each face uses its own normals and the whole texture. Coordinate lists
    # start at the top left, then bottom left, bottom right and top right.
    a = 0.5
    faces = [
        ((0, 0, 1), [(-a, a, a), (-a, -a, a), (a, -a, a), (a, a, a)]),
        ((1, 0, 0), [(a, a, a), (a, -a, a), (a, -a, -a), (a, a, -a)]),
        ((0, 0, -1), [(a, a, -a), (a, -a, -a), (-a, -a, -a), (-a, a, -a)]),
        ((-1, 0, 0), [(-a, a, -a), (-a, -a, -a), (-a, -a, a), (-a, a, a)]),
        ((0, 1, 0), [(-a, a, -a), (-a, a, a), (a, a, a), (a, a, -a)]),
        ((0, -1, 0), [(-a, -a, a), (-a, -a, -a), (a, -a, -a), (a, -a, a)]),
    ]
    uv = [(0, 0), (0, 1), (1, 1), (1, 0)]
    vertices = b"".join(struct.pack("<8f", *p, *normal, *tex) for normal, ps in faces for p, tex in zip(ps, uv))
    indices = bytes(4 * face + i for face in range(6) for i in (0, 1, 2, 0, 2, 3))
    binary = vertices + padded(indices) + embedded
    root = {
        "asset": {"version": "2.0", "generator": "SGL generate_assets.py"},
        "scene": 0,
        "scenes": [{"nodes": [0]}],
        "nodes": [
            {"children": [1, 2, 3]},
            {"mesh": 0, "translation": [-1.12, 0, 0], "rotation": [0, sin(0.13), 0, cos(0.13)]},
            {"mesh": 1, "scale": [0.65, 0.65, 0.65]},
            {"mesh": 2, "translation": [1.12, 0, 0], "rotation": [0, sin(-0.13), 0, cos(-0.13)]},
        ],
        "meshes": [{"primitives": [{"attributes": {"POSITION": 0, "NORMAL": 1, "TEXCOORD_0": 2},
                                    "indices": 3, "material": i}]} for i in range(3)],
        "materials": [{"pbrMetallicRoughness": m} for m in [
            {"baseColorTexture": {"index": 0}}, {"baseColorFactor": [0.64, 0.22, 0.82, 1]},
            {"baseColorTexture": {"index": 1}, "baseColorFactor": [0.8, 1, 0.8, 1]},
        ]],
        "textures": [{"source": 0}, {"source": 1}],
        "images": [{"uri": "textures/warm.png"}, {"bufferView": 2, "mimeType": "image/png"}],
        "accessors": [
            {"bufferView": 0, "componentType": 5126, "count": 24, "type": "VEC3", "min": [-a]*3, "max": [a]*3},
            {"bufferView": 0, "byteOffset": 12, "componentType": 5126, "count": 24, "type": "VEC3"},
            {"bufferView": 0, "byteOffset": 24, "componentType": 5126, "count": 24, "type": "VEC2"},
            {"bufferView": 1, "componentType": 5121, "count": 36, "type": "SCALAR"},
        ],
        "bufferViews": [
            {"buffer": 0, "byteLength": len(vertices), "byteStride": 32, "target": 34962},
            {"buffer": 0, "byteOffset": len(vertices), "byteLength": len(indices), "target": 34963},
            {"buffer": 0, "byteOffset": len(vertices) + len(padded(indices)), "byteLength": len(embedded)},
        ],
        "buffers": [{"byteLength": len(binary)}],
    }
    js = padded(json.dumps(root, separators=(",", ":")).encode(), b" ")
    binary = padded(binary)
    payload = struct.pack("<I4s", len(js), b"JSON") + js + struct.pack("<I4s", len(binary), b"BIN\0") + binary
    (assets / "boxes.glb").write_bytes(struct.pack("<4sII", b"glTF", 2, 12 + len(payload)) + payload)


if __name__ == "__main__":
    main()
