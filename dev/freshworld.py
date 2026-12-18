#!/usr/bin/env python3
"""After a road change: regenerate the play client's last played world from the same seed, player on the same spot.

freshworld.py [--world NAME]  closes the play client (it saves on exit), keeps level.dat, seed and player data, drops
every generated chunk and the road data, installs it as saves/play (the one the client opens), deletes the source world
and relaunches. A previous saves/play that was not the source is kept as play-old-<time>.
"""
import argparse
import shutil
import subprocess
import time
from pathlib import Path

WORKSPACE = Path(__file__).resolve().parents[3]
GAME = Path.home() / ".cache/studio/play/CountryRoads"
PLAY = ["python3", "tools/Studio/play.py", "CountryRoads"]


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--world", help="save folder to regenerate (default: the last played)")
    args = ap.parse_args()
    subprocess.run([*PLAY, "stop"], cwd=WORKSPACE, check=True)
    saves = GAME / "saves"
    source = saves / args.world if args.world else max(
        (w for w in saves.iterdir() if (w / "level.dat").is_file()), key=lambda w: (w / "level.dat").stat().st_mtime)
    fresh = saves / "fresh-tmp"
    shutil.rmtree(fresh, ignore_errors=True)
    shutil.copytree(source, fresh, ignore=shutil.ignore_patterns("session.lock", "dimensions", "region", "entities", "poi", "countryroads*"))
    play = saves / "play"
    if play.exists() and play != source:
        play.rename(saves / f"play-old-{int(time.time())}")
    shutil.rmtree(source)
    fresh.rename(play)
    print(f"regenerated '{source.name}' as saves/play")
    subprocess.run(PLAY, cwd=WORKSPACE, check=True)


if __name__ == "__main__":
    main()
