#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
S=dev/server/stress
F=dev/compat/jars/1.20.1-forge
NEW=${NEW:-$S/jars/fh1.jar}
N=${NAME:-wc-1201}
MODS=($F/Terralith_*.jar $F/tectonic-*.jar $F/BiomesOPlenty-*.jar $F/TerraBlender-*.jar $F/GlitchCore-*.jar $F/repurposed_structures-*.jar $F/dungeons-and-taverns-*.jar $F/Towns-and-Towers-*.jar $F/cristellib-*.jar $F/lithostitched-*.jar)
rm -rf dev/server/.work/$N
( while sleep 30; do P=$(pgrep -f "work/$N/" | head -1); [[ -z $P ]] && continue; jc="$(dirname $(readlink /proc/$P/exe))/jcmd"; [[ -x $jc ]] || jc=jcmd
  echo "MEM t=$SECONDS rssMB=$(( $(ps -o rss= -p $P) / 1024 )) threads=$(ls /proc/$P/task | wc -l) heap=$($jc $P GC.heap_info 2>/dev/null | grep -o -E 'total [0-9]+K, used [0-9]+K' | head -1) queued=$(grep -c CR-PLANTIME dev/server/.work/$N/server.log 2>/dev/null)"; done ) &
L=$!
python3 $S/wglong.py --mc 1.20.1 --loader forge --seed 12345 --port 25663 --xmx 8G --timeout 1800 --name $N --jar $NEW --mods $MODS --jvm=-Dcountryroads.tracePlans=true -- "execute positioned 8000 70 0 run countryroads latency 4" 2>&1 | grep -E "^boot|CR-LATENCY|FAIL" | cut -c1-200
kill $L
