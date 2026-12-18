#!/usr/bin/env python3
"""Places where a road meets a bridge deck two or more blocks higher: bridgedrop.py WORLD X Z R."""
import importlib.util
import sys
from pathlib import Path

s = importlib.util.spec_from_file_location("t", Path(__file__).with_name("topmap.py"))
t = importlib.util.module_from_spec(s)
s.loader.exec_module(t)
ROAD = ("dirt_path", "packed_mud", "coarse_dirt", "rooted_dirt", "gravel", "mud_brick")
DECK = ("stone", "stone_bricks", "cobblestone", "andesite", "_planks", "_slab")

world, x0, z0, r = Path(sys.argv[1]), int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
region = world / "dimensions/minecraft/overworld/region"
cache = {}


def top(x, z):
    k = (x >> 4, z >> 4)
    if k not in cache:
        c = t.chunk(region, *k)
        cache[k] = t.tops(c) if c else None
    return cache[k] and cache[k][(z & 15) * 16 + (x & 15)]


found = []
for x in range(x0 - r, x0 + r):
    for z in range(z0 - r, z0 + r):
        a = top(x, z)
        if not a or not any(w in a[0] for w in ROAD):
            continue
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            b = top(x + dx, z + dz)
            # a deck: the same kind of block goes on for three more columns beyond the edge
            if b and b[1] - a[1] >= 2 and any(b[0] == w or (w.startswith("_") and b[0].endswith(w)) for w in DECK):
                run = [top(x + dx * k, z + dz * k) for k in (2, 3, 4)]
                if all(c and c[1] == b[1] for c in run):
                    found.append((x, a[1], z, b[1]))
                    break
groups = []
for p in found:
    for g in groups:
        if abs(g[0][0] - p[0]) + abs(g[0][2] - p[2]) < 12:
            g.append(p)
            break
    else:
        groups.append([p])
for g in groups:
    print(f"DROP at {g[0][0]},{g[0][2]}: road y{g[0][1]}, deck y{g[0][3]} ({len(g)} columns)")
print(f"BRIDGEDROPS {len(groups)}")
