#!/bin/sh
# Release tests of beta.25: two servers at a time, then joins, then the big pregen on 26.4.1.
cd "$(dirname "$0")/../.." || exit 1
export XMX=4G NOPERKS=1
W=dev/server/.work; mkdir -p $W
run() { MC=$1 dev/server/loaders.sh "$2" "$3" > "$W/rel25-$1-$2.txt" 2>&1; echo "$1 $2 $(grep -hE '^LOADER|^CR-HASH' "$W/rel25-$1-$2.txt" | sort -u | tr '\n' ' ')"; }
join() { python3 dev/server/join.py --mc "$1" --loader "$2" --port 25651 > "$W/join25-$1-$2.txt" 2>&1; echo "$1 $(grep -E '^JOIN|^FAIL' "$W/join25-$1-$2.txt" || echo "JOIN $2 no result")"; }
(for t in "26.4.1 fabric" "26.4.1 forge" "1.21.1 neoforge" "1.20.1 fabric"; do set -- $t; run $1 $2 25631; done) &
(for t in "26.4.1 neoforge" "1.21.1 fabric" "1.21.1 forge" "1.20.1 forge"; do set -- $t; run $1 $2 25633; done) &
wait
for t in "26.4.1 fabric" "26.4.1 neoforge" "26.4.1 forge" "26.4 neoforge" "26.4 forge" "1.21.1 neoforge" "1.20.1 forge"; do set -- $t; join $1 $2; done
python3 dev/server/wg.py --mc 26.4.1 --seed 12345 --name big25 --xmx 8G --port 25631 --timeout 7200 -- "execute positioned 0 70 0 run countryroads oraclecheck 2000" "execute positioned 0 70 0 run countryroads pregen 2048" "execute positioned 0 70 0 run countryroads check 2000" > $W/big25.txt 2>&1; echo "BIG exit $? $(grep -hoE 'CR-(CHECK|ORACLE)[^,]*(PASS|FAIL).*|CR-HASH.*' $W/big25.txt | tail -4 | tr '\n' ' ')"
