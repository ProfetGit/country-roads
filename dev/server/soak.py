#!/usr/bin/env python3
"""Server soak test: drive a real dedicated server through a scenario (Chunky pregens, restarts, crashes, our dev
commands) with other mods installed and print hard numbers, so one build can be compared with another and with
"no Country Roads".

soak.py --name N [--profile P] [--mc 26.3] [--loader fabric] [--seed 12345] [--jar CR.jar | --no-mod]
        [--mods a.jar ...] [--datapack zip_or_dir ...] [--level-type T] [--xmx 6G] [--port 25595]
        [--jvm=-Dx=y ...] [--config FILE] [--cpus 0-7] [--jfr] [--boot-timeout 900] [--step-timeout 1800] [--keep]
        -- STEP [STEP ...]
soak.py --compare A B [C ...]

Steps: chunky:R | chunky:R@X,Z | cmd:<console command> | wait:<regex> | sleep:<s> | restart | kill
Work dir dev/server/.work/soak-<name>/, result dev/server/soak/results/<name>.json. Profiles: dev/server/soak/profiles.json
(command-line scalars override the profile, lists mods/datapack/jvm are added to it). With --jfr the first boot
records soak.jfr, later boots soak-2.jfr, ... (jfrtop.py takes several files).
"""
import argparse
import glob
import importlib.util
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WS = ROOT.parents[1]
PROFILES = HERE / "soak/profiles.json"
RESULTS = HERE / "soak/results"
sys.path.insert(0, str(WS / "tools/ModJar"))
_spec = importlib.util.spec_from_file_location("modjar_smoke", WS / "tools/ModJar/smoke.py")
ms = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(ms)
sys.path.insert(0, str(WS / "tools/ModTest"))
import slots  # noqa: E402

JCMD = "/usr/lib/jvm/java-25-openjdk/bin/jcmd"
CLK = os.sysconf("SC_CLK_TCK")
KEEPUP = re.compile(r"Can't keep up!.*?Running (\d+)\s*ms")
NOTICE = re.compile(r"Road planning is very slow|generate now and get their roads|Chunks generate on threads")
CR_CAP = 400


class StepTimeout(Exception):
    pass


class ServerDied(Exception):
    pass


def mod_jar(loader: str, mc: str) -> Path:
    spec = importlib.util.spec_from_file_location("wg_mod", HERE / "wg.py")
    wg = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(wg)
    return wg.mod_jar(loader, mc)


def children(pid: int) -> list[int]:
    out = []
    try:
        for t in os.listdir(f"/proc/{pid}/task"):
            try:
                out += [int(x) for x in Path(f"/proc/{pid}/task/{t}/children").read_text().split()]
            except OSError:
                pass
    except OSError:
        pass
    return out


def tree(pid: int) -> list[int]:
    seen, todo = [], [pid]
    while todo:
        p = todo.pop()
        if p in seen:
            continue
        seen.append(p)
        todo += children(p)
    return seen


def read_proc(pid: int):
    """(cpu seconds, VmHWM MB, threads) of one process, or None."""
    try:
        stat = Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
        cpu = (int(stat[11]) + int(stat[12])) / CLK
        hwm = threads = 0
        for line in Path(f"/proc/{pid}/status").read_text().splitlines():
            if line.startswith("VmHWM:"):
                hwm = int(line.split()[1]) / 1024
            elif line.startswith("Threads:"):
                threads = int(line.split()[1])
        return cpu, hwm, threads
    except (OSError, IndexError, ValueError):
        return None


class Sampler(threading.Thread):
    """Reads /proc of the server (and children) every 2 s."""

    def __init__(self):
        super().__init__(daemon=True)
        self.lock = threading.Lock()
        self.pid = None
        self.cpu_done = 0.0
        self.cpu_cur = 0.0
        self.peak_rss = 0.0
        self.max_threads = 0
        self.stop_flag = False

    def set_pid(self, pid):
        with self.lock:
            self.cpu_done += self.cpu_cur
            self.cpu_cur = 0.0
            self.pid = pid

    def sample(self):
        with self.lock:
            pid = self.pid
        if pid is None:
            return
        cpu = rss = th = 0
        for p in tree(pid):
            r = read_proc(p)
            if r:
                cpu += r[0]
                rss += r[1]
                th += r[2]
        with self.lock:
            self.cpu_cur = max(self.cpu_cur, cpu)
            self.peak_rss = max(self.peak_rss, rss)
            self.max_threads = max(self.max_threads, th)

    def run(self):
        while not self.stop_flag:
            self.sample()
            time.sleep(2)

    def snap(self):
        self.sample()
        with self.lock:
            return self.cpu_done + self.cpu_cur, self.peak_rss, self.max_threads

    def reset_window(self):
        with self.lock:
            self.max_threads = 0


class Run:
    def __init__(self, a, work: Path, cmd: list[str], has_cr: bool, deadline_log=None):
        self.a = a
        self.work = work
        self.cmd = cmd
        self.has_cr = has_cr
        self.log = work / "server.log"
        self.proc = None
        self.pos = 0
        self.lines: list[tuple[float, str]] = []
        self.partial = ""
        self.sampler = Sampler()
        self.sampler.start()
        self.boots = 0

    def pump(self):
        """Read new bytes of the log into self.lines, stamped with the read time."""
        try:
            with open(self.log, "rb") as f:
                f.seek(self.pos)
                data = f.read()
        except OSError:
            return
        if not data:
            return
        self.pos += len(data)
        text = self.partial + data.decode("utf-8", "replace")
        parts = text.split("\n")
        self.partial = parts.pop()
        now = time.time()
        self.lines += [(now, p.rstrip("\r")) for p in parts]

    def alive(self):
        return self.proc is not None and self.proc.poll() is None

    def boot(self):
        self.boots += 1
        cmd = list(self.cmd)
        if self.a.jfr:
            name = "soak.jfr" if self.boots == 1 else f"soak-{self.boots}.jfr"
            at = 1 + (3 if cmd[0] == "taskset" else 0)
            cmd[at:at] = [f"-XX:StartFlightRecording=filename={self.work / name},settings=profile,dumponexit=true",
                          "-XX:FlightRecorderOptions:stackdepth=256"]
        mark = len(self.lines)
        out = open(self.log, "ab")
        self.proc = subprocess.Popen(cmd, cwd=self.work, stdin=subprocess.PIPE, stdout=out, stderr=subprocess.STDOUT, text=True)
        self.sampler.set_pid(self.proc.pid)
        return mark

    def send(self, line: str):
        try:
            self.proc.stdin.write(line + "\n")
            self.proc.stdin.flush()
        except (OSError, ValueError):
            raise ServerDied("server stdin closed")

    def wait_line(self, rx, since: int, timeout: float, tick=0.25):
        """First line at index >= since matching rx: (index, match) or None when the timeout runs out. Raises
        ServerDied when the server exits before a match."""
        rx = re.compile(rx) if isinstance(rx, str) else rx
        end = time.time() + timeout
        i = since
        while True:
            self.pump()
            while i < len(self.lines):
                m = rx.search(self.lines[i][1])
                if m:
                    return i, m
                i += 1
            if not self.alive():
                self.pump()
                while i < len(self.lines):
                    m = rx.search(self.lines[i][1])
                    if m:
                        return i, m
                    i += 1
                raise ServerDied(f"server exited with {self.proc.returncode}")
            if time.time() > end:
                return None
            time.sleep(tick)

    def java_pid(self):
        if not self.alive():
            return None
        for p in tree(self.proc.pid):
            try:
                if Path(f"/proc/{p}/comm").read_text().strip() == "java":
                    return p
            except OSError:
                pass
        return self.proc.pid

    def thread_dump(self, step: str):
        pid = self.java_pid()
        if pid is None:
            return None
        jcmd = JCMD if os.path.exists(JCMD) else "jcmd"
        out = self.work / f"threads-{re.sub(r'[^A-Za-z0-9_.-]+', '_', step)}.txt"
        try:
            r = subprocess.run([jcmd, str(pid), "Thread.print"], capture_output=True, text=True, timeout=90)
            out.write_text(r.stdout + r.stderr)
            return str(out)
        except (OSError, subprocess.TimeoutExpired) as e:
            out.write_text(f"jcmd failed: {e}\n")
            return str(out)

    def kill(self):
        if self.proc and self.proc.poll() is None:
            for p in tree(self.proc.pid):
                try:
                    os.kill(p, signal.SIGKILL)
                except OSError:
                    pass
            try:
                self.proc.wait(30)
            except subprocess.TimeoutExpired:
                pass
        self.pump()

    def stop(self, timeout=180):
        """Console stop; returns (seconds, clean)."""
        t0 = time.time()
        try:
            self.send("stop")
        except ServerDied:
            pass
        while self.alive() and time.time() - t0 < timeout:
            self.sampler.sample()
            self.pump()
            time.sleep(0.25)
        clean = not self.alive()
        if not clean:
            self.kill()
        else:
            self.proc.wait()
        self.pump()
        return time.time() - t0, clean


def analyse(lines: list[str]) -> dict:
    keep = []
    errors = exc = notices = 0
    cr, seen, fail = [], set(), False
    for line in lines:
        m = KEEPUP.search(line)
        if m:
            keep.append(int(m.group(1)))
        elif "Can't keep up!" in line:
            keep.append(0)
        if "/ERROR]" in line:
            errors += 1
        if "Exception" in line:
            exc += 1
        if NOTICE.search(line):
            notices += 1
        if "CR-" in line:
            res = line[line.index("CR-"):]
            if res == "CR-IDLE" or res in seen:
                continue
            seen.add(res)
            if len(cr) < CR_CAP:
                cr.append(res)
            if "FAIL" in res:
                fail = True
    return {"cantKeepUp": len(keep), "cantKeepUpSumMs": sum(keep), "cantKeepUpMaxMs": max(keep, default=0),
            "errors": errors, "exceptions": exc, "notices": notices, "crFail": fail, "crLines": cr}


def merge_analysis(parts: list[dict]) -> dict:
    cr, seen = [], set()
    for p in parts:
        for l in p["crLines"]:
            if l not in seen and len(cr) < CR_CAP:
                seen.add(l)
                cr.append(l)
    return {"cantKeepUp": sum(p["cantKeepUp"] for p in parts), "cantKeepUpSumMs": sum(p["cantKeepUpSumMs"] for p in parts),
            "cantKeepUpMaxMs": max((p["cantKeepUpMaxMs"] for p in parts), default=0),
            "errors": sum(p["errors"] for p in parts), "exceptions": sum(p["exceptions"] for p in parts),
            "notices": sum(p["notices"] for p in parts), "crFail": any(p["crFail"] for p in parts), "crLines": cr}


PROGRESS = re.compile(r"Processed:\s*(\d+)\s*chunks")
FINISHED = re.compile(r"Task finished")


def step_chunky(r: Run, arg: str, timeout: float) -> dict:
    m = re.fullmatch(r"(\d+)(?:@(-?\d+),(-?\d+))?", arg)
    if not m:
        raise SystemExit(f"bad chunky step '{arg}': chunky:R or chunky:R@X,Z")
    radius, x, z = m.group(1), m.group(2) or "0", m.group(3) or "0"
    since = len(r.lines)
    for c in ("chunky world minecraft:overworld", f"chunky center {x} {z}", f"chunky radius {radius}", "chunky quiet 5"):
        r.send(c)
        time.sleep(0.3)
    r.send("chunky start")
    t0 = time.time()
    events = [(t0, 0)]
    last, total, done_at = 0, None, None
    i = since
    confirmed = False
    end = t0 + timeout
    while done_at is None:
        r.pump()
        while i < len(r.lines):
            ts, line = r.lines[i]
            i += 1
            if not confirmed and re.search(r"chunky confirm", line, re.I):
                r.send("chunky confirm")
                confirmed = True
            pm = PROGRESS.search(line)
            if pm and ("Task running" in line or FINISHED.search(line)):
                n = int(pm.group(1))
                if n > last:
                    events.append((ts, n))
                    last = n
            if FINISHED.search(line):
                total, done_at = last, ts
                break
        if done_at:
            break
        if not r.alive():
            raise ServerDied(f"server exited with {r.proc.returncode} during chunky")
        if time.time() > end:
            raise StepTimeout(f"chunky:{arg} not finished after {timeout:.0f} s (processed {last})")
        time.sleep(0.25)
    events.append((done_at, last))
    secs = done_at - t0
    stall = max(b[0] - a[0] for a, b in zip(events, events[1:])) if len(events) > 1 else secs
    return {"seconds": secs, "chunks": total, "cps": (total / secs if secs else 0), "longestStallS": stall,
            "progressLines": len(events) - 2}


def idle_poll(r: Run, timeout: float):
    mark = len(r.lines)
    end = time.time() + timeout
    while True:
        m = len(r.lines)
        r.send("countryroads idle")
        if r.wait_line(r"CR-IDLE", m, 3):
            return
        if time.time() > end:
            raise StepTimeout("countryroads idle never reported")
        _ = mark


def run_step(r: Run, step: str, timeout: float, extra: dict) -> dict:
    kind, _, arg = step.partition(":")
    if kind == "chunky":
        return step_chunky(r, arg, timeout)
    if kind == "cmd":
        r.send(arg)
        if r.has_cr:
            idle_poll(r, timeout)
        else:
            time.sleep(2)
        return {}
    if kind == "wait":
        if r.wait_line(arg, len(r.lines), timeout) is None:
            raise StepTimeout(f"no line matched /{arg}/ in {timeout:.0f} s")
        return {}
    if kind == "sleep":
        time.sleep(float(arg))
        return {}
    if step in ("restart", "kill"):
        res = {}
        if step == "restart":
            secs, clean = r.stop()
            res["stopS"] = secs
            if not clean:
                extra["fail"].append("server did not stop")
                res["stopFailed"] = True
        else:
            r.kill()
        boot_s = boot(r, timeout=extra["boot_timeout"])
        res["bootS"] = boot_s
        return res
    raise SystemExit(f"unknown step '{step}'")


def boot(r: Run, timeout: float) -> float:
    t0 = time.time()
    mark = r.boot()
    if r.wait_line(r"Done \(\d", mark, timeout) is None:
        raise StepTimeout(f"server did not finish booting in {timeout:.0f} s")
    return time.time() - t0


def build_args():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--name")
    ap.add_argument("--compare", nargs="+")
    ap.add_argument("--profile")
    ap.add_argument("--mc")
    ap.add_argument("--loader", choices=ms.ALL_LOADERS)
    ap.add_argument("--seed", default="12345")
    ap.add_argument("--jar")
    ap.add_argument("--no-mod", action="store_true")
    ap.add_argument("--mods", nargs="*", default=[])
    ap.add_argument("--datapack", action="append", default=[])
    ap.add_argument("--level-type")
    ap.add_argument("--xmx")
    ap.add_argument("--port", type=int, default=25595)
    ap.add_argument("--jvm", action="append", default=[])
    ap.add_argument("--config")
    ap.add_argument("--cpus")
    ap.add_argument("--jfr", action="store_true")
    ap.add_argument("--boot-timeout", type=float, default=900)
    ap.add_argument("--step-timeout", type=float, default=1800)
    ap.add_argument("--keep", action="store_true")
    ap.add_argument("steps", nargs="*")
    return ap.parse_args()


def apply_profile(a):
    prof = {}
    if a.profile:
        profs = json.loads(PROFILES.read_text())
        if a.profile not in profs:
            sys.exit(f"no profile '{a.profile}' in {PROFILES} (have: {', '.join(profs)})")
        prof = profs[a.profile]
    a.mc = a.mc or prof.get("mc", "26.3")
    a.loader = a.loader or prof.get("loader", "fabric")
    a.level_type = a.level_type if a.level_type is not None else prof.get("level_type", "")
    a.xmx = a.xmx or prof.get("xmx", "4G")
    mods = []
    for pat in prof.get("mods", []):
        found = sorted(glob.glob(str(ROOT / pat)))
        if not found:
            sys.exit(f"profile '{a.profile}': no mod matches {pat} (looked in {ROOT})")
        mods += found
    a.mods = mods + list(a.mods)
    a.datapack = [str(ROOT / d) if not os.path.isabs(d) else d for d in prof.get("datapack", [])] + list(a.datapack)
    a.jvm = list(prof.get("jvm", [])) + list(a.jvm)
    for m in a.mods:
        if not Path(m).is_file():
            sys.exit(f"mod not found: {m}")


def setup(a, work: Path):
    if not a.keep:
        shutil.rmtree(work, ignore_errors=True)
    shutil.rmtree(work / "mods", ignore_errors=True)
    (work / "mods").mkdir(parents=True)
    (work / "tmp").mkdir(exist_ok=True)
    (work / "eula.txt").write_text("eula=true\n")
    for f in work.glob("threads-*.txt"):
        f.unlink()
    for d in map(Path, a.datapack):
        if not d.exists():
            sys.exit(f"datapack not found: {d}")
        (work / "world" / "datapacks").mkdir(parents=True, exist_ok=True)
        (shutil.copytree if d.is_dir() else shutil.copy)(d, work / "world" / "datapacks" / d.name)
    if a.config:
        (work / "config").mkdir(exist_ok=True)
        shutil.copy(a.config, work / "config" / "countryroads.json")
    (work / "server.properties").write_text(
        f"online-mode=false\nserver-ip=127.0.0.1\nserver-port={a.port}\nlevel-seed={a.seed}\n"
        "generate-structures=true\nview-distance=4\nsimulation-distance=4\nspawn-protection=0\ndifficulty=peaceful\n"
        "max-tick-time=-1\npause-when-empty-seconds=-1\nsync-chunk-writes=false\nenable-query=false\nenable-rcon=false\n"
        + (f"level-type={a.level_type}\n" if a.level_type else ""))
    jar = None
    if not a.no_mod:
        jar = Path(a.jar) if a.jar else mod_jar(a.loader, a.mc)
        if not jar.is_file():
            sys.exit(f"jar not found: {jar}")
    own = any(Path(m).name.startswith("fabric-api-") for m in a.mods)
    fapi = [ms.fabric_api(a.mc)] if a.loader in ("fabric", "quilt") and not own else []
    for j in [*([jar] if jar else []), *fapi, *map(Path, a.mods)]:
        shutil.copy(j, work / "mods")
    cmd = ms.command(a.mc, a.loader, work)
    cmd = [c.replace("-Xmx2G", f"-Xmx{a.xmx}") for c in cmd]
    if (work / "user_jvm_args.txt").exists():
        (work / "user_jvm_args.txt").write_text(f"-Xmx{a.xmx}\n" + "".join(j + "\n" for j in a.jvm))
    cmd = cmd[:1] + a.jvm + cmd[1:]
    if a.cpus:
        cmd = ["taskset", "-c", a.cpus] + cmd
    return cmd, jar


def fmt_step(s: dict) -> str:
    bits = []
    for k, label in (("cps", "cps"), ("chunks", "chunks"), ("longestStallS", "stall"), ("bootS", "boot"), ("stopS", "stop")):
        if k in s:
            v = s[k]
            bits.append(f"{label} {v:.1f}" if isinstance(v, float) else f"{label} {v}")
    if s.get("cantKeepUp"):
        bits.append(f"keepUp {s['cantKeepUp']}x/{s['cantKeepUpMaxMs']}ms")
    if s.get("errors") or s.get("exceptions"):
        bits.append(f"err {s['errors']}/exc {s['exceptions']}")
    if s.get("notices"):
        bits.append(f"notices {s['notices']}")
    if s.get("timeout"):
        bits.append("TIMEOUT")
    return ", ".join(bits)


def print_table(res: dict):
    rows = [("step", "secs", "cpuS", "rssMB", "thr", "numbers")]
    for s in res["steps"]:
        rows.append((s["step"], f"{s['seconds']:.0f}", f"{s['cpuS']:.0f}", f"{s['peakRssMB']:.0f}", str(s["maxThreads"]), fmt_step(s)))
    t = res["totals"]
    rows.append(("TOTAL", f"{t['seconds']:.0f}", f"{t['cpuS']:.0f}", f"{t['peakRssMB']:.0f}", str(t["maxThreads"]), fmt_step(t)))
    w = [max(len(r[i]) for r in rows) for i in range(5)]
    for r in rows:
        print("  ".join(c.ljust(w[i]) if i == 0 else c.rjust(w[i]) for i, c in enumerate(r[:5])) + "  " + r[5])


def soak(a) -> int:
    if not a.name:
        sys.exit("--name is required")
    if not a.steps:
        sys.exit("no steps: soak.py --name N ... -- chunky:160 restart")
    apply_profile(a)
    work = HERE / ".work" / f"soak-{a.name}"
    cmd, jar = setup(a, work)
    work.joinpath("server.log").write_bytes(b"")
    RESULTS.mkdir(parents=True, exist_ok=True)
    res = {"name": a.name, "args": {k: v for k, v in vars(a).items() if k not in ("steps",)}, "stepsRequested": a.steps,
           "jar": ({"name": jar.name, "bytes": jar.stat().st_size} if jar else None),
           "mods": [Path(m).name for m in a.mods], "steps": [], "boots": [], "failures": [], "verdict": None}
    extra = {"fail": res["failures"], "boot_timeout": a.boot_timeout}
    r = Run(a, work, cmd, has_cr=jar is not None)
    t_all = time.time()
    seg_analyses, ok = [], True
    todo = [("boot", None)] + [(s, s) for s in a.steps]
    with slots.slot("server", f"soak {a.name}"):
        try:
            for idx, (label, step) in enumerate(todo):
                name = f"{idx}:{label}" if label == "boot" else label
                cpu0, _, _ = r.sampler.snap()
                r.sampler.reset_window()
                mark = len(r.lines)
                t0 = time.time()
                out, timed_out = {}, False
                try:
                    if step is None:
                        out = {"bootS": boot(r, a.boot_timeout)}
                    else:
                        out = run_step(r, step, a.step_timeout, extra)
                except StepTimeout as e:
                    timed_out = True
                    res["failures"].append(f"{label}: {e}")
                    out = {"timeout": True, "reason": str(e)}
                    dump = r.thread_dump(label if step else "boot")
                    if dump:
                        out["threadDump"] = dump
                except ServerDied as e:
                    timed_out = True
                    res["failures"].append(f"{label}: {e}")
                    out = {"died": True, "reason": str(e)}
                r.pump()
                cpu1, rss, thr = r.sampler.snap()
                an = analyse([l for _, l in r.lines[mark:]])
                seg_analyses.append(an)
                d = {"step": name, "seconds": time.time() - t0, "cpuS": cpu1 - cpu0, "peakRssMB": rss, "maxThreads": thr, **an, **out}
                res["steps"].append(d)
                if "bootS" in out:
                    res["boots"].append(out["bootS"])
                if an["crFail"]:
                    res["failures"].append(f"{label}: CR- line contains FAIL")
                if timed_out:
                    ok = False
                    break
        finally:
            if r.alive():
                if ok:
                    secs, clean = r.stop()
                    if not clean:
                        res["failures"].append("server did not stop at the end")
                else:
                    r.kill()
            r.sampler.stop_flag = True
            r.pump()
    cpu, rss, thr = r.sampler.snap() if False else (r.sampler.cpu_done + r.sampler.cpu_cur, r.sampler.peak_rss, r.sampler.max_threads)
    tot = merge_analysis(seg_analyses)
    chunky = [s for s in res["steps"] if s["step"].startswith("chunky")]
    tot.update({"step": "TOTAL", "seconds": time.time() - t_all, "cpuS": cpu, "peakRssMB": rss, "maxThreads": thr,
                "bootS": sum(res["boots"])})
    if chunky:
        tot["chunks"] = sum(s.get("chunks") or 0 for s in chunky)
        tot["cps"] = tot["chunks"] / sum(s["seconds"] for s in chunky)
        tot["longestStallS"] = max(s.get("longestStallS", 0) for s in chunky)
    res["totals"] = tot
    res["verdict"] = "FAIL" if res["failures"] or any(s.get("timeout") or s.get("died") for s in res["steps"]) else "PASS"
    (RESULTS / f"{a.name}.json").write_text(json.dumps(res, indent=1))
    print_table(res)
    for f in res["failures"]:
        print("FAIL:", f)
    print(f"{res['verdict']}  log {work / 'server.log'}  result {RESULTS / (a.name + '.json')}")
    return 0 if res["verdict"] == "PASS" else 1


def compare(names: list[str]) -> int:
    rs = []
    for n in names:
        p = RESULTS / f"{n}.json"
        if not p.exists():
            sys.exit(f"no result {p}")
        rs.append(json.loads(p.read_text()))

    def ratio(b, v):
        return f"{v / b:.2f}x" if b else "-"

    def line(label, group):
        base = group[0] or {}
        out = []
        for k, lab, f in (("seconds", "secs", "{:.0f}"), ("cps", "cps", "{:.1f}"), ("longestStallS", "longestStall", "{:.0f}"),
                          ("cpuS", "cpuS", "{:.0f}"), ("peakRssMB", "rssMB", "{:.0f}"), ("bootS", "bootS", "{:.0f}"),
                          ("stopS", "stopS", "{:.0f}"), ("cantKeepUp", "keepUp", "{:.0f}"), ("cantKeepUpMaxMs", "keepUpMaxMs", "{:.0f}"),
                          ("errors", "errors", "{:.0f}"), ("exceptions", "exc", "{:.0f}")):
            vals = [g.get(k) if g else None for g in group]
            if all(v is None for v in vals):
                continue
            if k in ("errors", "exceptions", "cantKeepUp", "cantKeepUpMaxMs") and not any(vals):
                continue
            txt = " -> ".join("n/a" if v is None else f.format(v) for v in vals)
            if k in ("seconds", "cpuS") and base.get(k) and len(group) > 1 and group[1] and group[1].get(k) is not None:
                txt += f" ({ratio(base[k], group[1][k])})"
            out.append(f"{lab} {txt}")
        if any(g and g.get("timeout") for g in group):
            out.append("TIMEOUT in " + ",".join(str(i) for i, g in enumerate(group) if g and g.get("timeout")))
        print(f"{label:<22} " + "  ".join(out))

    print("runs: " + "  ".join(f"[{i}] {r['name']} ({r['verdict']}, jar {r['jar']['name'] if r['jar'] else 'none'})" for i, r in enumerate(rs)))
    n = max(len(r["steps"]) for r in rs)
    for i in range(n):
        group = [r["steps"][i] if i < len(r["steps"]) else None for r in rs]
        label = next(g["step"] for g in group if g)
        line(label, group)
    line("TOTAL", [r["totals"] for r in rs])
    return 0


def main() -> int:
    a = build_args()
    if a.compare:
        return compare(a.compare)
    return soak(a)


if __name__ == "__main__":
    sys.exit(main())
