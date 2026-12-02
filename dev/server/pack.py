#!/usr/bin/env python3
"""Big-modpack harness: copy an installed modpack server (its mods, configs, scripts), put this Country Roads jar in,
boot it on a fresh world, run commands, print the CR-* lines and what the log says about Country Roads.

pack.py --pack ~/.local/share/atlauncher/servers/Craftoria --name craftoria --jar J [--add x.jar ...] [--drop glob ...]
        [--seed S] [--port P] [--xmx 10G] [--jvm=-D...] -- "execute positioned ... run countryroads check 120" ...

The copy is a reflink copy in dev/server/.work/pack-<name>/ (the pack's own folder is never written). The server is
started straight from the loader's unix_args.txt (no server starter, no download). Exit 1 when the server fails to
start, a command does not finish, a line has FAIL, or the server does not stop.
"""
import argparse
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
WS = HERE.parents[3]
sys.path.insert(0, str(WS / "tools/ModTest"))
import slots  # noqa: E402

SKIP = {"world", "logs", "crash-reports", "backups", "simplebackups", "local", "cache", "dynamic-data-pack-cache"}


def java_of(pack: Path) -> str:
    for s in ("run.sh", "startserver.sh", "start.sh"):
        f = pack / s
        if f.exists():
            m = re.search(r"(/\S+/bin/java)\b", f.read_text(errors="replace"))
            if m:
                return m.group(1)
    return "java"


def loader_args(work: Path) -> Path:
    for pat in ("libraries/net/neoforged/neoforge/*/unix_args.txt", "libraries/net/minecraftforge/forge/*/unix_args.txt"):
        found = sorted(work.glob(pat))
        if found:
            return found[-1]
    sys.exit("no NeoForge/Forge unix_args.txt in the pack's libraries")


def wait_for(log: Path, proc, pattern: str, timeout: float, start: int = 0) -> bool:
    end = time.time() + timeout
    rx = re.compile(pattern)
    while time.time() < end:
        if rx.search(log.read_text(errors="replace")[start:]):
            return True
        if proc.poll() is not None:
            return False
        time.sleep(0.5)
    return False


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--pack", required=True, help="installed modpack server folder")
    ap.add_argument("--name", required=True)
    ap.add_argument("--jar", help="Country Roads jar to put in (replaces any countryroads*.jar)")
    ap.add_argument("--add", nargs="*", default=[], help="extra mod jars")
    ap.add_argument("--drop", nargs="*", default=[], help="globs of pack mods to leave out")
    ap.add_argument("--seed", default="12345")
    ap.add_argument("--port", type=int, default=25790)
    ap.add_argument("--xmx", default="10G")
    ap.add_argument("--boot-timeout", type=float, default=1200)
    ap.add_argument("--timeout", type=float, default=1800)
    ap.add_argument("--jvm", action="append", default=[])
    ap.add_argument("cmds", nargs="*")
    a = ap.parse_args()
    pack = Path(a.pack).expanduser()
    work = HERE / ".work" / f"pack-{a.name}"
    shutil.rmtree(work, ignore_errors=True)
    work.mkdir(parents=True)
    for p in pack.iterdir():
        if p.name in SKIP or p.name.startswith("world") or p.suffix in (".log", ".lock"):
            continue
        subprocess.run(["cp", "-a", "--reflink=auto", str(p), str(work / p.name)], check=True)
    mods = work / "mods"
    for j in mods.glob("countryroads*.jar"):
        j.unlink()
    for g in a.drop:
        for j in mods.glob(g):
            print(f"dropped {j.name}")
            j.unlink()
    if a.jar:  # named countryroads*.jar whatever the file is called, so the run knows to wait for its commands
        name = Path(a.jar).name
        shutil.copy(a.jar, mods / (name if name.startswith("countryroads") else "countryroads-" + name))
    for j in a.add:
        shutil.copy(j, mods)
    (work / "eula.txt").write_text("eula=true\n")
    props = work / "server.properties"
    keep = [l for l in (props.read_text().splitlines() if props.exists() else [])
            if l.split("=")[0] not in ("online-mode", "server-ip", "server-port", "level-seed", "level-name", "max-tick-time",
                                       "pause-when-empty-seconds", "spawn-protection", "white-list", "enforce-whitelist",
                                       "enable-rcon", "enable-query", "difficulty", "view-distance", "simulation-distance")]
    props.write_text("\n".join(keep + [
        "online-mode=false", "server-ip=127.0.0.1", f"server-port={a.port}", f"level-seed={a.seed}", "level-name=world",
        "max-tick-time=-1", "pause-when-empty-seconds=-1", "spawn-protection=0", "white-list=false", "enforce-whitelist=false",
        "enable-rcon=false", "enable-query=false", "difficulty=normal", "view-distance=8", "simulation-distance=6"]) + "\n")
    args = loader_args(work)
    (work / "user_jvm_args.txt").write_text(f"-Xmx{a.xmx}\n-Xms2G\n" + "".join(j + "\n" for j in a.jvm))
    cmd = [java_of(pack), "@user_jvm_args.txt", "@" + str(args.relative_to(work)), "nogui"]
    log = work / "server.log"
    ok = True
    with slots.slot("server", f"countryroads pack {a.name}"), open(log, "w") as out:
        t0 = time.time()
        proc = subprocess.Popen(cmd, cwd=work, stdin=subprocess.PIPE, stdout=out, stderr=subprocess.STDOUT, text=True)
        try:
            if not wait_for(log, proc, r"Done \(\d", a.boot_timeout):
                print("FAIL server did not start")
                print("\n".join(log.read_text(errors="replace").splitlines()[-40:]))
                return 1
            print(f"boot {time.time() - t0:.0f} s ({len(list(mods.glob('*.jar')))} jars)")
            has_cr = any(mods.glob("countryroads*.jar"))
            t1 = time.time()
            for c in a.cmds:
                mark = len(log.read_text(errors="replace"))
                proc.stdin.write(c + "\n")
                proc.stdin.flush()
                end = time.time() + a.timeout
                while has_cr:
                    proc.stdin.write("countryroads idle\n")
                    proc.stdin.flush()
                    if wait_for(log, proc, r"CR-IDLE", 3, mark):
                        break
                    if time.time() > end or proc.poll() is not None:
                        print(f"FAIL command did not finish in {a.timeout:.0f} s: {c}")
                        ok = False
                        break
                if not has_cr:
                    time.sleep(5)
                print(f"cmd {time.time() - t1:.0f} s: {c}")
                t1 = time.time()
            t2 = time.time()
            proc.stdin.write("stop\n")
            proc.stdin.flush()
            try:
                proc.wait(300)
                print(f"stop {time.time() - t2:.0f} s")
            except subprocess.TimeoutExpired:
                print("FAIL server did not stop in 300 s")
                ok = False
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait()
    seen = set()
    for line in log.read_text(errors="replace").splitlines():
        if "CR-" in line:
            res = line[line.index("CR-"):]
            if res in seen or res == "CR-IDLE":
                continue
            seen.add(res)
            print(res[:400])
            if "FAIL" in res:
                ok = False
        elif re.search(r"countryroads|Country Roads", line, re.I) and re.search(r"WARN|ERROR|FATAL|Exception|FAILED", line):
            print("LOG " + line[:400])
    print(f"total {time.time() - t0:.0f} s, log {log}")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
