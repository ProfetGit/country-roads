#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
S=dev/server/stress
F=dev/compat/jars/1.20.1-forge
NEW=$S/jars/p3.jar
OLD=forge-1.20.1/build/libs/countryroads-1.0.0-beta.7+1.20.1-forge.jar
rm -rf dev/server/.work/dhv
python3 dev/server/wg.py --mc 1.20.1 --loader forge --seed 12345 --port 25674 --xmx 6G --timeout 900 --name dhv --keep --jar $NEW -- "time set day" 2>&1 | grep -E "^boot|FAIL" | cut -c1-150
W=dev/server/.work/dhv/world
( python3 $S/dh_test.py --jar $NEW --world $W --name dhv-new --mods $F/DistantHorizons-*.jar --minutes ${MIN:-6} | sed 's/^/NEW /' ) &
( sleep 20; python3 $S/dh_test.py --jar $OLD --world $W --name dhv-old --mods $F/DistantHorizons-*.jar --minutes ${MIN:-6} | sed 's/^/OLD /' ) &
wait
