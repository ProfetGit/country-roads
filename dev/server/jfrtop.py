#!/usr/bin/env python3
"""Where did the CPU go: summarise the execution samples of a JFR recording.

jfrtop.py <file.jfr> [more.jfr ...] [--top 25] [--match countryroads]

Prints samples per thread group, the share of all samples with a frame matching --match (how much CPU the mod
uses) split by thread group, the top leaf frames among those samples and the top first-matching frame from the
top of the stack (the mod method that led there).
"""
import argparse
import re
import subprocess
import sys
from collections import Counter

JFR = "/usr/lib/jvm/java-25-openjdk/bin/jfr"


def samples(path):
    """Yield (thread name, [frames from the top]) for each jdk.ExecutionSample, streaming."""
    proc = subprocess.Popen([JFR, "print", "--events", "jdk.ExecutionSample", "--stack-depth", "64", path],
                            stdout=subprocess.PIPE, text=True, errors="replace")
    thread, frames, in_stack = None, [], False
    for line in proc.stdout:
        s = line.strip()
        if s.startswith("jdk.ExecutionSample"):
            if thread is not None:
                yield thread, frames
            thread, frames, in_stack = "?", [], False
        elif s.startswith("sampledThread"):
            m = re.search(r'"([^"]*)"', s)
            thread = m.group(1) if m else "?"
        elif s.startswith("stackTrace"):
            in_stack = True
        elif in_stack:
            if s == "]" or s == "":
                in_stack = False
            elif s.startswith("..."):
                continue
            else:
                frames.append(re.sub(r"\s+line:\s*\d+\s*$", "", s))
    if thread is not None:
        yield thread, frames
    proc.wait()


def group(name):
    g = re.sub(r"([-_ #]?\d+)+$", "", name)
    g = re.sub(r"-\d+-", "-", g)
    return g or name


def pct(n, total):
    return f"{100 * n / total:5.1f}%" if total else "   -"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("files", nargs="+")
    ap.add_argument("--top", type=int, default=25)
    ap.add_argument("--match", default="io.github.profetgit.countryroads")
    a = ap.parse_args()
    rx = re.compile(a.match)
    total = 0
    by_group, mod_group, leaf, first = Counter(), Counter(), Counter(), Counter()
    for f in a.files:
        for thread, frames in samples(f):
            total += 1
            g = group(thread)
            by_group[g] += 1
            idx = next((i for i, fr in enumerate(frames) if rx.search(fr)), None)
            if idx is not None:
                mod_group[g] += 1
                leaf[frames[0]] += 1
                first[frames[idx]] += 1
    if not total:
        print("no jdk.ExecutionSample events")
        return 1
    print(f"samples: {total}")
    print("\n== samples per thread group ==")
    for g, n in by_group.most_common(a.top):
        print(f"{n:8d} {pct(n, total)}  {g}")
    mod = sum(mod_group.values())
    print(f"\n== samples with a frame matching /{a.match}/: {mod} = {pct(mod, total).strip()} of all ==")
    for g, n in mod_group.most_common(a.top):
        print(f"{n:8d} {pct(n, total)} of all, {pct(n, by_group[g])} of the group  {g}")
    print(f"\n== top {a.top} leaf frames among matching samples ==")
    for fr, n in leaf.most_common(a.top):
        print(f"{n:8d} {pct(n, mod)}  {fr}")
    print(f"\n== top {a.top} first matching frame from the top ==")
    for fr, n in first.most_common(a.top):
        print(f"{n:8d} {pct(n, mod)}  {fr}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
