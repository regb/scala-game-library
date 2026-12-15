#!/usr/bin/env python3
"""Generate the example's three boxes, its pendulum and two original 2x2 textures."""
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
    write_glb(assets / "boxes.glb", root, binary)
    write_pendulum(assets / "pendulum.glb", vertices, indices, a)


def write_glb(path, root, binary):
    js = padded(json.dumps(root, separators=(",", ":")).encode(), b" ")
    binary = padded(binary)
    payload = struct.pack("<I4s", len(js), b"JSON") + js + struct.pack("<I4s", len(binary), b"BIN\0") + binary
    path.write_bytes(struct.pack("<4sII", b"glTF", 2, 12 + len(payload)) + payload)


def write_pendulum(path, vertices, indices, a):
    """A weight on a rod that swings from a pivot, which a second clip lowers."""
    def turned(degrees):
        half = degrees * 3.14159265358979 / 360
        return (0, 0, sin(half), cos(half))

    swing_times = struct.pack("<3f", 0, 1, 2)
    swing = b"".join(struct.pack("<4f", *turned(d)) for d in (-30, 30, -30))
    drop_times = struct.pack("<2f", 0, 0.5)
    drop = struct.pack("<6f", 0, 1.2, 0, 0, 0.9, 0)
    keys = swing_times + swing + drop_times + drop
    binary = vertices + padded(indices) + keys
    root = {
        "asset": {"version": "2.0", "generator": "SGL generate_assets.py"},
        "scene": 0,
        "scenes": [{"nodes": [0]}],
        "nodes": [
            {"name": "Pivot", "translation": [0, 1.2, 0], "children": [1]},
            {"name": "Arm", "rotation": list(turned(-30)), "children": [2, 3]},
            {"name": "Rod", "mesh": 0, "translation": [0, -0.3, 0], "scale": [0.06, 0.6, 0.06]},
            {"name": "Weight", "mesh": 1, "translation": [0, -0.6, 0], "scale": [0.25, 0.25, 0.25]},
        ],
        "meshes": [{"primitives": [{"attributes": {"POSITION": 0, "NORMAL": 1, "TEXCOORD_0": 2},
                                    "indices": 3, "material": i}]} for i in range(2)],
        "materials": [{"pbrMetallicRoughness": {"baseColorFactor": color}} for color in
                      ([0.8, 0.8, 0.8, 1], [0.95, 0.75, 0.1, 1])],
        "animations": [
            {"name": "Swing", "channels": [{"sampler": 0, "target": {"node": 1, "path": "rotation"}}],
             "samplers": [{"input": 4, "output": 5, "interpolation": "LINEAR"}]},
            {"name": "Drop", "channels": [{"sampler": 0, "target": {"node": 0, "path": "translation"}}],
             "samplers": [{"input": 6, "output": 7}]},
        ],
        "accessors": [
            {"bufferView": 0, "componentType": 5126, "count": 24, "type": "VEC3", "min": [-a]*3, "max": [a]*3},
            {"bufferView": 0, "byteOffset": 12, "componentType": 5126, "count": 24, "type": "VEC3"},
            {"bufferView": 0, "byteOffset": 24, "componentType": 5126, "count": 24, "type": "VEC2"},
            {"bufferView": 1, "componentType": 5121, "count": 36, "type": "SCALAR"},
            {"bufferView": 2, "componentType": 5126, "count": 3, "type": "SCALAR", "min": [0], "max": [2]},
            {"bufferView": 2, "byteOffset": 12, "componentType": 5126, "count": 3, "type": "VEC4"},
            {"bufferView": 2, "byteOffset": 60, "componentType": 5126, "count": 2, "type": "SCALAR", "min": [0], "max": [0.5]},
            {"bufferView": 2, "byteOffset": 68, "componentType": 5126, "count": 2, "type": "VEC3"},
        ],
        "bufferViews": [
            {"buffer": 0, "byteLength": len(vertices), "byteStride": 32, "target": 34962},
            {"buffer": 0, "byteOffset": len(vertices), "byteLength": len(indices), "target": 34963},
            {"buffer": 0, "byteOffset": len(vertices) + len(padded(indices)), "byteLength": len(keys)},
        ],
        "buffers": [{"byteLength": len(binary)}],
    }
    write_glb(path, root, binary)


if __name__ == "__main__":
    main()
