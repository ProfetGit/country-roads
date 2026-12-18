#!/usr/bin/env python3
"""Top-down PNG of a generated world, roads in bright orange: topmap.py WORLD X Z R OUT.png [SCALE]."""
import gzip
import struct
import sys
import zlib
from pathlib import Path

from PIL import Image

ROAD = ("dirt_path", "packed_mud", "coarse_dirt", "rooted_dirt", "gravel", "_slab", "planks", "cobblestone", "mud_brick")
SKIP = ("air", "leaves", "short_grass", "tall_grass", "fern", "snow", "flower", "litter", "vine", "petals")
COLOURS = (("water", (50, 90, 190)), ("lava", (230, 90, 20)), ("sand", (214, 202, 150)), ("snow", (240, 244, 250)),
           ("grass_block", (96, 140, 70)), ("stone", (130, 130, 130)), ("log", (90, 70, 45)), ("dirt", (130, 100, 70)))


def nbt(d):
    i = 0

    def take(n):
        nonlocal i
        v = d[i:i + n]
        i += n
        return v

    def num(f, n):
        return struct.unpack(f, take(n))[0]

    def text():
        return take(num(">H", 2)).decode("utf-8", "replace")

    def val(t):
        if t in (1, 2, 3, 4, 5, 6):
            return num(*{1: (">b", 1), 2: (">h", 2), 3: (">i", 4), 4: (">q", 8), 5: (">f", 4), 6: (">d", 8)}[t])
        if t == 7:
            return take(num(">i", 4))
        if t == 8:
            return text()
        if t == 9:
            et = take(1)[0]
            return [val(et) for _ in range(num(">i", 4))]
        if t == 10:
            o = {}
            while (tt := take(1)[0]) != 0:
                k = text()
                o[k] = val(tt)
            return o
        if t == 11:
            return [num(">i", 4) for _ in range(num(">i", 4))]
        if t == 12:
            return [num(">Q", 8) for _ in range(num(">i", 4))]
        raise ValueError(t)

    t = take(1)[0]
    text()
    return val(t)


def chunk(region_dir, cx, cz):
    f = region_dir / f"r.{cx >> 5}.{cz >> 5}.mca"
    if not f.is_file():
        return None
    with f.open("rb") as h:
        h.seek(4 * ((cx & 31) + (cz & 31) * 32))
        loc = int.from_bytes(h.read(4), "big")
        if not loc:
            return None
        h.seek((loc >> 8) * 4096)
        length = int.from_bytes(h.read(4), "big")
        kind = h.read(1)[0]
        raw = h.read(length - 1)
    return nbt(zlib.decompress(raw) if kind == 2 else gzip.decompress(raw) if kind == 1 else raw)


def tops(c):
    """(name, y) of the highest block that is not air or plants, per column."""
    out = [None] * 256
    for s in sorted(c.get("sections", []), key=lambda s: -s["Y"]):
        states = s.get("block_states")
        if not states:
            continue
        names = [(p if isinstance(p, str) else p.get("Name") or p.get("id") or p.get("")).split(":")[1].split("[")[0] for p in states["palette"]]
        data = states.get("data")
        bits = max(4, (len(names) - 1).bit_length())
        per = 64 // bits
        for y in range(15, -1, -1):
            for k in range(256):
                if out[k] is None:
                    j = y * 256 + k
                    n = names[(data[j // per] >> (j % per * bits)) & ((1 << bits) - 1)] if data else names[0]
                    if not any(n == w or (w != "air" and w in n and not n.endswith("_block")) for w in SKIP):
                        out[k] = (n, s["Y"] * 16 + y)
        if all(out):
            break
    return out


def main():
    world, x0, z0, r = Path(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
    out, scale = sys.argv[5], int(sys.argv[6]) if len(sys.argv) > 6 else 2
    region = world / "dimensions/minecraft/overworld/region"
    if not region.is_dir():
        region = world / "region"
    img = Image.new("RGB", (2 * r, 2 * r), (20, 20, 20))
    for cx in range((x0 - r) >> 4, ((x0 + r) >> 4) + 1):
        for cz in range((z0 - r) >> 4, ((z0 + r) >> 4) + 1):
            c = chunk(region, cx, cz)
            if not c:
                continue
            for k, top in enumerate(tops(c)):
                px, pz = cx * 16 + (k & 15) - (x0 - r), cz * 16 + (k >> 4) - (z0 - r)
                if not top or not (0 <= px < 2 * r and 0 <= pz < 2 * r):
                    continue
                name, y = top
                if any(w in name for w in ROAD):
                    col = (255, 140, 0)
                else:
                    col = next((v for w, v in COLOURS if w in name), (110, 110, 100))
                    shade = 0.75 + max(-40, min(80, y - 63)) / 250
                    col = tuple(min(255, int(v * shade)) for v in col)
                img.putpixel((px, pz), col)
    img.resize((2 * r * scale, 2 * r * scale), Image.NEAREST).save(out)


if __name__ == "__main__":
    main()
