#!/usr/bin/env python3
"""Sort the height faults of a hunt.py --why run by cause: why.py TAG [KIND]."""
import collections
import json
import sys
from pathlib import Path


def samples(line):
    head, *rest = line.split(" ")[5:]
    i = int(head[2:])
    out = []
    for part in rest:
        k, kind, y, ground, flags = part.split(":")
        out.append((int(k), kind, float(y), int(ground), flags))
    return i, out


def cause(kind, line):
    i, s = samples(line)
    by = {a[0]: a for a in s}
    off = (lambda a: a[3] - a[2]) if kind == "trench" else (lambda a: a[2] - a[3])
    if kind == "step":
        j = max((k for k in by if k + 1 in by), key=lambda k: abs(by[k + 1][2] - by[k][2]) if abs(k - i) < 4 else 0)
        a, b = by[j], by[j + 1]
        return f"{a[1]}{'p' if 'p' in a[4] else ''}>{b[1]}{'p' if 'p' in b[4] else ''}"
    bad = [a for a in s if a[1] == "G" and off(a) >= 5 and abs(a[0] - i) < 24]
    if any("p" in a[4] for a in bad):
        return "bad sample is pinned (shared road / street)"
    lo, hi = min((a[0] for a in bad), default=i), max((a[0] for a in bad), default=i)
    near = [a for a in s if lo - 16 <= a[0] <= hi + 16]
    tags = [name for name, test in (("pin", lambda a: "p" in a[4]), ("deck", lambda a: a[1] == "B"), ("tunnel", lambda a: a[1] == "T"),
                                    ("connector", lambda a: "c" in a[4])) if any(test(a) for a in near)]
    return "near " + "+".join(tags) if tags else "open road"


def main():
    d = json.loads((Path(__file__).parent / "hunt" / f"{sys.argv[1]}.json").read_text())
    groups = collections.defaultdict(list)
    for seed, v in d.items():
        for line in v["why"]:
            kind, x, z, size = line.split(" ")[:4]
            if len(sys.argv) < 3 or kind == sys.argv[2]:
                groups[kind, cause(kind, line)].append((int(size), seed, int(x), int(z)))
    for key, v in sorted(groups.items(), key=lambda g: -len(g[1])):
        print(len(v), *key, "e.g.", sorted(v, reverse=True)[:2])


if __name__ == "__main__":
    main()
