#!/usr/bin/env python3
"""DH test: a 1.20.1 Forge singleplayer client with Distant Horizons (+ terrain mods) on a prepared world. Every 30 s a
jcmd dump of the client JVM: how many DH- threads are inside Country Roads (waiting on road plans), how many planner
threads run, and the size of DH's LOD database. dh_test.py --jar J --world W --name N [--mods ...] [--minutes 10]"""
import argparse, re, shutil, subprocess, sys, threading, time
from pathlib import Path
HERE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(HERE))
import wg  # noqa: E402
sys.path.insert(0, str(wg.WS / "tools/ModTest"))
import client  # noqa: E402

ap = argparse.ArgumentParser()
ap.add_argument("--jar", required=True)
ap.add_argument("--world", required=True)
ap.add_argument("--name", required=True)
ap.add_argument("--mods", nargs="*", default=[])
ap.add_argument("--minutes", type=float, default=10)
a = ap.parse_args()
work = HERE / ".work" / a.name
game = work / "game"
stop = threading.Event()

def pid():
    for p in Path("/proc").iterdir():
        if not p.name.isdigit():
            continue
        try:
            if str(game) in (p / "cmdline").read_bytes().decode(errors="ignore") and "java" in (p / "exe").resolve().name:
                return p.name
        except OSError:
            pass
    return None

def monitor():
    t0 = time.time()
    while not stop.wait(30):
        p = pid()
        if not p:
            continue
        jc = Path(Path(f"/proc/{p}/exe").resolve()).parent / "jcmd"
        try:
            dump = subprocess.run([str(jc) if jc.exists() else "jcmd", p, "Thread.print"], capture_output=True, text=True, timeout=60).stdout
        except Exception as e:
            print("dump failed", e, flush=True)
            continue
        blocks = dump.split("\n\n")
        dh = [b for b in blocks if b.startswith('"DH-')]
        dh_cr = [b for b in dh if "countryroads" in b]
        dh_wait = [b for b in dh_cr if "plansNear" in b or "CompletableFuture" in b]
        planners = [b for b in blocks if b.startswith('"CountryRoads-planner') and "RUNNABLE" in b.split("\n")[1]]
        db = sum(f.stat().st_size for f in (game / "saves/scene").rglob("*.sqlite*")) if (game / "saves/scene").exists() else 0
        print(f"DH t={int(time.time()-t0)} dhThreads={len(dh)} dhInCountryRoads={len(dh_cr)} dhWaitingOnPlans={len(dh_wait)} plannersRunning={len(planners)} lodDbMB={db/1e6:.1f}", flush=True)
        if dh_wait and not getattr(monitor, "saved", False):
            (work / "dh_wait_dump.txt").write_text(dump)
            monitor.saved = True

threading.Thread(target=monitor, daemon=True).start()
with wg.slots.slot("client", f"countryroads dh {a.name}"):
    res = client.run(mc="1.20.1", loader="forge", out=work / "out", game=game, mods=[Path(a.jar)] + [Path(m) for m in a.mods],
                     world=Path(a.world), timeout=int(a.minutes * 60), props={"countryroads.tracePlans": "true"}, label=a.name)
stop.set()
log = Path(res.get("log") or "")
txt = log.read_text(errors="ignore") if log.exists() else ""
print("client", res.get("status"), res.get("session_exit"), "notes:", res.get("notes"))
print("CR-PLANTIME lines", len(re.findall("CR-PLANTIME", txt)), "| DH lines", len(re.findall(r"(?i)distant.?horizons|\[DH", txt)),
      "| errors", len(re.findall(r"/ERROR\]|Exception", txt)))
bad = [l for l in txt.splitlines() if re.search(r"(?i)(DistantHorizons|DH).*(error|fail|unsupported|opengl)|Exception in|Crash", l)]
for l in bad[:15]:
    print("  ", l[:220])
print("log", log)
