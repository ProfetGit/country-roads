#!/bin/sh
# Release checks on the newest shipped version: village replay, a 4k pregen painted check, unit tests, remaining client joins.
cd "$(dirname "$0")/../.." || exit 1
MC=${MC:-26.4}
P="execute positioned 0 70 0 run countryroads"
python3 dev/server/wg.py --mc "$MC" --seed 12345 --name rel-big --port 25641 --xmx 10G --timeout 3000 -- "$P oraclecheck 2000" "$P pregen 2048" "$P check 2000"
echo "BIG=$?"
./gradlew -q :26.3-fabric:test
echo "UNIT=$?"
for j in "26.4 forge" "1.21.1 neoforge" "1.21.1 forge" "1.20.1 fabric"; do
    set -- $j
    python3 dev/server/join.py --mc "$1" --loader "$2" --port 25653 2>&1 | grep '^JOIN' | sed "s/^/$1 /"
done
