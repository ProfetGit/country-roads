#!/usr/bin/env python3
"""Ugly-road sweep over many seeds: hunt.py [--seeds S ...] [--radius R] [--tag T] [--compare TAG] [--jobs N].

Plans every road in the square around 0,0 of each seed (countryroads ugly), prints faults per kind and seed and writes
dev/server/hunt/TAG.json. Exit 1 while any fault is left.
"""
import argparse
import collections
import json
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

HERE = Path(__file__).resolve().parent
USER_SEEDS = ["-1417759741572162843", "-773058120", "2475282789905510192"]
# places the user reported, outside the square around 0,0: "seed@x,z"
SPOTS = [f"{USER_SEEDS[0]}@{at}" for at in ("1600,2300", "-450,740", "300,1900")]
SEEDS = SPOTS + USER_SEEDS + ["12345", "424242", "1", "-7781", "777", "2024", "31337", "-5550123", "8675309"]


def one(args, index, seed):
    name = f"hunt{index}"
    world, _, at = seed.partition("@")
    command = f"countryroads ugly {400 if at else args.radius}"
    if at:
        command = "execute positioned {} 70 {} run {}".format(*at.split(","), command)
    r = subprocess.run([sys.executable, str(HERE / "wg.py"), "--seed", world, "--name", name, "--port", str(25660 + index),
                        "--timeout", "1800", *[f"--jvm={j}" for j in args.jvm], *(["--jvm=-Dcountryroads.uglyWhy=true"] if args.why else []), *([] if not args.jar else ["--jar", args.jar]),
                        "--", command], capture_output=True, text=True)
    faults, summary, why = [], None, []
    log = HERE / ".work" / name / "server.log"
    retries = [l[l.index("CR-RETRY"):].strip() for l in log.read_text(errors="replace").splitlines() if "CR-RETRY" in l] if log.is_file() else []
    for line in r.stdout.splitlines():
        if line.startswith("CR-UGLY "):
            _, kind, x, z, size, edge, where = line.split()
            faults.append({"kind": kind, "x": int(x), "z": int(z), "size": int(size), "edge": edge, "where": where})
        elif line.startswith("CR-WHY "):
            why.append(line[7:])
        elif line.startswith("CR-UGLYSUM"):
            summary = line
    if summary is None:
        print(f"seed {seed}: NO RESULT\n" + r.stdout[-2000:] + r.stderr[-2000:])
    else:
        print(f"seed {seed}: {summary[11:]}", flush=True)
    return seed, {"summary": summary, "faults": faults, "why": why, "retries": retries}


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--seeds", nargs="*", default=SEEDS)
    ap.add_argument("--radius", type=int, default=1500)
    ap.add_argument("--tag", default="now")
    ap.add_argument("--compare")
    ap.add_argument("--jobs", type=int, default=3)
    ap.add_argument("--jar")
    ap.add_argument("--jvm", action="append", default=[], help="extra server JVM arg, repeatable: --jvm=-Dx=y")
    ap.add_argument("--why", action="store_true", help="keep the samples around each height fault in TAG.json")
    args = ap.parse_args()
    with ThreadPoolExecutor(args.jobs) as pool:
        out = dict(pool.map(lambda p: one(args, *p), enumerate(args.seeds)))
    (HERE / "hunt").mkdir(exist_ok=True)
    (HERE / "hunt" / f"{args.tag}.json").write_text(json.dumps(out, indent=1))
    base = json.loads((HERE / "hunt" / f"{args.compare}.json").read_text()) if args.compare else {}
    now = collections.Counter(f["kind"] for s in out.values() for f in s["faults"])
    was = collections.Counter(f["kind"] for k, s in base.items() if k in out for f in s["faults"])
    for kind in sorted(set(now) | set(was)):
        print(f"{kind:12} {now[kind]:5}" + (f"  was {was[kind]}" if args.compare else ""))
    missing = sum(s["summary"] is None for s in out.values())
    for kind in sorted(now):
        tags = collections.Counter(f["where"] for s in out.values() for f in s["faults"] if f["kind"] == kind)
        print(f"  {kind:12} " + " ".join(f"{k}:{v}" for k, v in tags.most_common()))
    print(f"HUNT faults={sum(now.values())} seeds={len(out)} missing={missing}")
    return 1 if now or missing else 0


if __name__ == "__main__":
    sys.exit(main())
