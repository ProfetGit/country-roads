#!/usr/bin/env python3
"""Compile targets and list each error once: dev/errors.py :26.4-fabric [...]"""
import re
import subprocess
import sys
from pathlib import Path

root = Path(__file__).resolve().parents[1]
init = root / "dev" / ".maxerr.gradle"
init.write_text('allprojects { tasks.withType(JavaCompile).configureEach { options.compilerArgs.addAll(["-Xmaxerrs","500"]) } }\n')
r = subprocess.run(["./gradlew", "-q", "--continue", f"-Dorg.gradle.java.installations.paths={Path.home()}/Tools/jdk21,{Path.home()}/Tools/jdk17", "-I", str(init), *[f"{t}:compileJava" for t in sys.argv[1:]]], cwd=root, capture_output=True, text=True)
init.unlink()
text = r.stdout + r.stderr
seen = set()
for m in re.finditer(r"versions/([^/]+)/build/\S*?/java/io/github/profetgit/countryroads/(\S+\.java):(\d+): error: (.*)\n(.*)\n.*\n((?:  .*\n)*)", text):
    target, f, line, what, code, info = m.groups()
    if (f, line, what) not in seen:
        seen.add((f, line, what))
        print(target, f"{f}:{line}", what, "|", code.strip()[:120], "|", " ".join(x.strip() for x in info.splitlines()[:2])[:140])
print(len(seen), "errors, gradle exit", r.returncode)
if r.returncode and not seen:
    print(text[-3000:])
