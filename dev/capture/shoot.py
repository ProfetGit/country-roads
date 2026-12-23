#!/usr/bin/env python3
"""Client stills of generated roads: pregenerate around a point on a seed (server), pick camera shots along the roads
(countryroads shots), then play the world in the real client off-screen and keep one frame per shot.

shoot.py --seed 12345 --at -120 1916 [--radius 300] [--name look] [--mods x.jar ...]
Output: dev/capture/out/<name>/<label>.png and sheet.png. Uses tools/ClientCapture (client slot) and dev/server/wg.py.
"""
import argparse
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WS = ROOT.parents[1]
SEG = 100


def capture_1211(a, scene: Path, raw: Path, count: int) -> str:
    sys.path.insert(0, str(WS / "tools/ModTest"))
    import client
    build = HERE / ".work" / a.name / "capmod"
    shutil.rmtree(build, ignore_errors=True)
    build.mkdir(parents=True)
    moddev = ROOT / "versions/1.21.1-neoforge/build/moddev/artifacts"
    cp = [*moddev.glob("*-merged.jar"), *(Path.home() / ".gradle/caches/modules-2/files-2.1").glob("net.neoforged*/**/*.jar")]
    subprocess.run(["javac", "-nowarn", "-proc:none", "--release", "21", "-cp", ":".join(map(str, cp)), "-d", str(build),
                    str(HERE / "nf1211/Capture.java")], check=True)
    shutil.copytree(HERE / "nf1211/META-INF", build / "META-INF")
    subprocess.run(["jar", "--create", "--file", str(build / "crcapture.jar"), "-C", str(build), "crcapture", "-C", str(build), "META-INF"], check=True)
    jar = a.jar or next((ROOT / "versions/1.21.1-neoforge/build/libs").glob(f"*{version()}+1.21.1-neoforge.jar"))
    r = client.run(mc=a.mc, loader="neoforge", out=HERE / ".work" / a.name / "client", game=HERE / ".work" / a.name / "game",
                   mod_jars=[Path(jar).resolve(), build / "crcapture.jar"], mods=[Path(m).resolve() for m in a.mods], world=scene,
                   props={"cap.dir": raw.resolve(), "cap.every": SEG, "cap.frames": count},
                   options={"xmx": "4G"}, width=1280, height=720, timeout=300, film=None, label="countryroads shots")
    return Path(r["log"]).read_text(errors="replace")[-3000:]


def version() -> str:
    return re.search(r"^mod\.version=(.+)$", (ROOT / "gradle.properties").read_text(), re.M).group(1).strip()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--seed", default="12345")
    ap.add_argument("--at", nargs=2, type=int, required=True)
    ap.add_argument("--radius", type=int, default=300)
    ap.add_argument("--name", default="look")
    ap.add_argument("--mods", nargs="*", default=[])
    ap.add_argument("--time", type=int, default=5000)
    ap.add_argument("--jvm", action="append", default=[], help="extra server JVM arg (wg.py --jvm)")
    ap.add_argument("--shot", action="append", default=[], help="own camera 'x y z yaw pitch label' (repeatable)")
    ap.add_argument("--only", action="store_true", help="only the --shot cameras, not the road's own picks")
    ap.add_argument("--port", type=int, default=25591)
    ap.add_argument("--after", nargs="*", default=[], help="extra commands after pregen (e.g. 'countryroads staketest X Z keep')")
    ap.add_argument("--only-after", action="store_true", help="only the cameras the --after commands print (no road picks)")
    ap.add_argument("--jar", help="this Country Roads jar instead of the build's (wg.py --jar)")
    ap.add_argument("--datapack", action="append", default=[], help="wg.py --datapack (repeatable)")
    ap.add_argument("--config", help="wg.py --config: this countryroads.json for the server (e.g. dev/server/configs/no_bridges.json)")
    ap.add_argument("--regions", help="a saved world: copy its overworld region/entities/poi .mca files over the scene (look at a real world's chunks)")
    ap.add_argument("--region-files", nargs="*", default=[], help="with --regions: only these files, e.g. r.-47.523.mca")
    ap.add_argument("--mc", default="26.3", help="1.21.1: NeoForge server and client (dev/capture/nf1211), --mods go to both")
    ap.add_argument("--world", help="film this server world as it is (no server run; needs --shot cameras)")
    a = ap.parse_args()
    old = a.mc == "1.21.1"
    x, z = a.at
    p = f"execute positioned {x} 80 {z} run countryroads"
    run = subprocess.CompletedProcess([], 0, "") if a.world else subprocess.run([sys.executable, str(ROOT / "dev/server/wg.py"), "--seed", a.seed, "--name", f"cap-{a.name}", "--port", str(a.port),
                          *(["--mc", a.mc, "--loader", "neoforge"] if old else []),
                          *(["--mods", *a.mods] if a.mods else []), *[f"--jvm={j}" for j in a.jvm], *(["--jar", a.jar] if a.jar else []), *[f"--datapack={d}" for d in a.datapack], *(["--config", a.config] if a.config else []),
                          "--", f"{p} pregen {a.radius + 128}", *a.after, *([] if a.only_after else [f"{p} shots {a.radius}"])], capture_output=True, text=True)
    print(run.stdout)
    shots = [] if a.only else [l.split()[1:] for l in run.stdout.splitlines() if l.startswith("CR-SHOT ") and "none" not in l]
    shots += [s.split() for s in a.shot]
    if run.returncode or not shots:
        print("FAIL no shots")
        return 1
    world = Path(a.world) if a.world else ROOT / f"dev/server/.work/cap-{a.name}/world"
    scene = HERE / ".work" / a.name / "world"
    shutil.rmtree(scene.parent, ignore_errors=True)
    shutil.copytree(world, scene)
    if a.regions:
        src = Path(a.regions) / "dimensions/minecraft/overworld"
        dst = scene / "dimensions/minecraft/overworld"
        for sub in ("region", "entities", "poi"):
            for f in sorted((src / sub).glob("*.mca")):
                if a.region_files and f.name not in a.region_files:
                    continue
                (dst / sub).mkdir(parents=True, exist_ok=True)
                shutil.copy2(f, dst / sub / f.name)
    dp = scene / "datapacks/crcam"
    fn = dp / "data/crcam/function"
    fn.mkdir(parents=True)
    fmt = '"pack_format": 48' if old else '"min_format": [107, 1], "max_format": 121'
    (dp / "pack.mcmeta").write_text('{"pack": {"description": "Country Roads camera (dev)", ' + fmt + '}}')
    tags = dp / "data/minecraft/tags/function"
    tags.mkdir(parents=True)
    (tags / "load.json").write_text('{"values": ["crcam:load"]}')
    (tags / "tick.json").write_text('{"values": ["crcam:tick"]}')
    (fn / "load.mcfunction").write_text(
        f"scoreboard objectives add crcam dummy\nscoreboard players set t crcam 0\ngamerule {'doDaylightCycle' if old else 'advance_time'} false\n"
        f"gamerule {'doWeatherCycle' if old else 'advance_weather'} false\ntime set {a.time}\nweather clear\n")
    lines = ["scoreboard players add t crcam 1", "gamemode spectator @a"]
    # segment 0 repeats the first shot while the client is still loading; its frame is dropped
    for i, s in enumerate([shots[0], *shots]):
        lo, hi = i * SEG, (i + 1) * SEG - 1
        if i == len(shots):
            hi = 1000000
        lines.append(f"execute if score t crcam matches {lo}..{hi} run tp @a {s[0]} {s[1]} {s[2]} {s[3]} {s[4]}")
        for extra in s[6:]:
            if extra.startswith("notice="):
                lines.append(f"execute if score t crcam matches {lo + 30} run countryroads notice {' '.join(extra[7:].split(','))}")
    (fn / "tick.mcfunction").write_text("\n".join(lines) + "\n")
    out = HERE / "out" / a.name
    shutil.rmtree(out / "raw", ignore_errors=True)
    if old:
        log = capture_1211(a, scene, out / "raw", len(shots))
    else:
        env = dict(os.environ, EVERY=str(SEG))
        cap = subprocess.run(["bash", str(WS / "tools/ClientCapture/run.sh"), "26.3", str(scene), str(out / "raw"), "40", str(len(shots) + 1)],
                             env=env, capture_output=True, text=True)
        log = cap.stdout[-2000:] + cap.stderr[-2000:]
    frames = sorted((out / "raw").glob("*.png"))
    if not old:
        frames = frames[1:]
    if len(frames) < len(shots):
        print(log)
        print(f"FAIL got {len(frames)} frames for {len(shots)} shots")
        return 1
    for f, s in zip(frames, shots):
        shutil.copy(f, out / f"{s[5]}.png")
    named = [str(out / f"{s[5]}.png") for s in shots]
    subprocess.run(["wb", "img", "sheet", *named, "--out", str(out / "sheet.png")], capture_output=True)
    print("shots:", ", ".join(s[5] for s in shots), "->", out)
    return 0


if __name__ == "__main__":
    sys.exit(main())
