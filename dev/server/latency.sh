#!/usr/bin/env bash
# Fresh-area load time now vs with the road shaping off: dev/server/latency.sh
cd "$(dirname "$0")/../.." || exit 1
lat() {
    python3 dev/server/wg.py --seed -1417759741572162843 --name "$1" --port "$2" ${3:+"$3"} -- "execute positioned 8000 70 0 run countryroads latency 4" \
        "execute positioned 0 70 8000 run countryroads latency 4" "execute positioned -6000 70 -3000 run countryroads latency 4" 2>&1 | grep -oE 'allMs=[0-9]+' | tr '\n' ' '
    echo
}
for r in 1 2; do
    echo "now $r: $(lat lat1 25661)"
    echo "shaping off $r: $(lat lat2 25662 --jvm=-Dcountryroads.oldShape=true)"
done
