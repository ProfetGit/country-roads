#!/usr/bin/env bash
# Painted check of the user's spots and the regression square: dev/server/spotcheck.sh
cd "$(dirname "$0")/../.." || exit 1
run() {
    echo "== $2"
    python3 dev/server/wg.py --seed "$1" --name "$2" --port "$3" -- "execute positioned $4 70 $5 run countryroads pregen 300" \
        "execute positioned $4 70 $5 run countryroads check 300" "execute positioned $4 70 $5 run countryroads docks 300" 2>&1 \
        | grep -E 'CR-CHECK |CR-DOCKS|CR-BREAK|Exception' | cut -c1-200
}
u=-1417759741572162843
run 12345 spot1 25681 -120 1916 > dev/server/.work/spot1.txt &
run $u spot2 25682 1600 2320 > dev/server/.work/spot2.txt &
run $u spot3 25683 -450 740 > dev/server/.work/spot3.txt &
wait
cat dev/server/.work/spot?.txt
