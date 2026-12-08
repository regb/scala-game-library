#!/usr/bin/env python3
"""Generate the four original kit pieces and the replacement texture."""
import json
from pathlib import Path
import struct
import zlib


def pad(data, byte=b"\0"):
    return data + byte * (-len(data) % 4)


def write_texture(path, width, height, rows):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(b"\x89PNG\r\n\x1a\n" +
                     chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)) +
                     chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))


def stone_swatches():
    rows = bytearray()
    for y in range(64):
        rows.append(0)  # PNG row filter
        for x in range(64):
            local = x % 32
            if local < 16:
                base = (94, 138, 158) if x < 32 else (169, 142, 108)
            else:
                base = (112, 154, 167) if x < 32 else (180, 153, 119)
            grain = (local * 13 + y * 19 + local * y * 7) % 19 - 9
            # Close horizontal strata in the bottom quarter for the extruded sides.
            band = -28 if y >= 46 and y % 5 in (0, 1) else 0
            rows.extend(channel + grain + band for channel in base)
    return rows


def write_model(path, nodes, meshes):
    """A mesh is a list of (color, boxes), one glTF primitive per color."""
    binary, views, accessors, materials = bytearray(), [], [], []

    def view(data, stride=None):
        entry = {"buffer": 0, "byteOffset": len(binary), "byteLength": len(data)}
        if stride:
            entry["byteStride"] = stride
        binary.extend(pad(data))
        views.append(entry)
        return len(views) - 1

    def accessor(source, component, count, kind, **fields):
        accessors.append({"bufferView": source, "componentType": component,
                          "count": count, "type": kind, **fields})
        return len(accessors) - 1

    def primitive(color, boxes):
        vertices, indices = [], []
        faces = [
            ((0, 0, 1), [(-1, 1, 1), (-1, -1, 1), (1, -1, 1), (1, 1, 1)]),
            ((1, 0, 0), [(1, 1, 1), (1, -1, 1), (1, -1, -1), (1, 1, -1)]),
            ((0, 0, -1), [(1, 1, -1), (1, -1, -1), (-1, -1, -1), (-1, 1, -1)]),
            ((-1, 0, 0), [(-1, 1, -1), (-1, -1, -1), (-1, -1, 1), (-1, 1, 1)]),
            ((0, 1, 0), [(-1, 1, -1), (-1, 1, 1), (1, 1, 1), (1, 1, -1)]),
            ((0, -1, 0), [(-1, -1, 1), (-1, -1, -1), (1, -1, -1), (1, -1, 1)]),
        ]
        for center, size in boxes:
            for normal, corners in faces:
                indices.extend(len(vertices) + i for i in (0, 1, 2, 0, 2, 3))
                for corner, uv in zip(corners, [(0, 0), (0, 1), (1, 1), (1, 0)]):
                    p = tuple(c + s * k / 2 for c, s, k in zip(center, size, corner))
                    vertices.append((*p, *normal, *uv))

        source = view(b"".join(struct.pack("<8f", *v) for v in vertices), 32)
        count = len(vertices)
        minimum = [min(v[i] for v in vertices) for i in range(3)]
        maximum = [max(v[i] for v in vertices) for i in range(3)]
        pos = accessor(source, 5126, count, "VEC3", min=minimum, max=maximum)
        normal = accessor(source, 5126, count, "VEC3", byteOffset=12)
        uv = accessor(source, 5126, count, "VEC2", byteOffset=24)
        index = accessor(view(struct.pack(f"<{len(indices)}H", *indices)), 5123, len(indices), "SCALAR")
        materials.append({"pbrMetallicRoughness": {"baseColorFactor": [*color, 1]}})
        return {"attributes": {"POSITION": pos, "NORMAL": normal, "TEXCOORD_0": uv},
                "indices": index, "material": len(materials) - 1}

    root = {
        "asset": {"version": "2.0", "generator": "SGL kit-placement"},
        "scene": 0, "scenes": [{"nodes": [0]}], "nodes": nodes,
        "meshes": [{"primitives": [primitive(color, boxes) for color, boxes in mesh]} for mesh in meshes],
        "materials": materials, "accessors": accessors, "bufferViews": views,
        "buffers": [{"byteLength": len(binary)}],
    }
    js = pad(json.dumps(root, separators=(",", ":")).encode(), b" ")
    chunks = struct.pack("<I4s", len(js), b"JSON") + js + struct.pack("<I4s", len(binary), b"BIN\0") + binary
    path.write_bytes(struct.pack("<4sII", b"glTF", 2, len(chunks) + 12) + chunks)


def main():
    assets = Path(__file__).parent / "assets"
    brass = bytes([0, 255, 237, 140, 255, 198, 74, 0, 242, 150, 62, 215, 108, 51])
    write_texture(assets / "textures" / "brass.png", 2, 2, brass)
    write_texture(assets / "textures" / "stone.png", 64, 64, stone_swatches())
    write_model(assets / "floor.glb", [{"mesh": 0, "translation": [3, 1, -2]}], [[
        ((0.12, 0.15, 0.16), [((0, 0, 0), (2, 0.16, 1.5))]),
        ((0.35, 0.42, 0.42), [((0, 0.08, 0), (1.89, 0.18, 1.39))]),
    ]])
    write_model(assets / "wall.glb", [{"mesh": 0, "scale": [1, 2, 1]}], [[
        ((0.28, 0.37, 0.40), [((x, y, 0), (1.14, 0.17, 0.62))
                              for x in (-0.60, 0.60) for y in (0.09, 0.28)]),
        ((0.43, 0.54, 0.55), [((0, 0.41, 0), (2.45, 0.10, 0.73)),
                             ((0, 0.02, 0), (2.45, 0.07, 0.73))]),
    ]])
    write_model(assets / "pillar.glb", [{"mesh": 0, "translation": [-1, -1.25, 1]}], [[
        ((0.28, 0.37, 0.40), [((0, 0.9, 0), (0.47, 1.7, 0.47))]),
        ((0.51, 0.58, 0.55), [((0, y, 0), (0.69, 0.23, 0.69)) for y in (0.1, 1.76)]),
    ]])
    write_model(assets / "prop.glb", [
        {"name": "Chest body", "mesh": 0, "translation": [1.5, -0.25, 0.75],
         "scale": [1, 0.8, 1], "children": [1]},
        {"name": "Lid hinge", "mesh": 1, "matrix": [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 1, -0.6, 1]},
    ], [
        [
            ((0.60, 0.26, 0.10), [((0, 0.5, 0), (1.6, 1, 1.2))]),
            ((0.38, 0.41, 0.36), [((x, 0.5, 0), (0.14, 0.98, 1.24)) for x in (-0.58, 0.58)]),
        ],
        [
            ((0.67, 0.33, 0.11), [((0, 0.11, 0.6), (1.65, 0.22, 1.23))]),
            ((0.80, 0.61, 0.24), [((0, 0.1, 1.24), (0.26, 0.24, 0.12))]),
        ],
    ])


if __name__ == "__main__":
    main()
