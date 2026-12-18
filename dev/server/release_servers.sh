#!/bin/sh
# Real server runs for the shipped versions and loaders (two at a time). Summaries in dev/server/.work/rel-*.txt
cd "$(dirname "$0")/../.." || exit 1
run() { MC=$1 dev/server/loaders.sh "$2" "$3" > "dev/server/.work/rel-$1-$2.txt" 2>&1; echo "$1 $2 done: $(grep -E '^LOADER' "dev/server/.work/rel-$1-$2.txt")"; }
for pair in "26.4 fabric 26.4 neoforge" "26.4 forge 1.21.1 fabric" "1.21.1 neoforge 1.21.1 forge" "1.20.1 fabric 1.20.1 forge"; do
    set -- $pair
    run "$1" "$2" 25631 &
    run "$3" "$4" 25633 &
    wait
done
