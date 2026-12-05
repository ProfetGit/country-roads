#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
D="$(cd "$(dirname "$0")" && pwd)"
J=dev/compat/jars/1.20.1-forge
CR=forge-1.20.1/build/libs/countryroads-1.0.0-beta.7+1.20.1-forge.jar
MODS=($J/Terralith_*.jar $J/tectonic-*.jar $J/BiomesOPlenty-*.jar $J/TerraBlender-*.jar $J/GlitchCore-*.jar $J/repurposed_structures-*.jar $J/dungeons-and-taverns-*.jar $J/Towns-and-Towers-*.jar $J/cristellib-*.jar $J/lithostitched-*.jar)
mkdir -p $D/dumps; rm -f $D/dumps/*
python3 $D/wglong.py --mc 1.20.1 --loader forge --seed 12345 --port 25653 --xmx 8G --timeout 600 --name s1-modscr2 --jar $CR --jvm=-Dcountryroads.tracePlans=true --mods $MODS -- "execute positioned 8000 70 0 run countryroads latency 4" > $D/hang.out 2>&1 &
W=$!
WD="$PWD/dev/server/.work/s1-modscr2"
for i in {1..30}; do
  sleep 60
  pid=""
  for p in /proc/[0-9]*; do [[ "$(readlink $p/cwd 2>/dev/null)" == "$WD" && "$(readlink $p/exe)" == *java* ]] && pid=${p#/proc/}; done
  [[ -z $pid ]] && { kill -0 $W 2>/dev/null || break; continue; }
  jc="$(dirname $(readlink /proc/$pid/exe))/jcmd"; [[ -x $jc ]] || jc=jcmd
  $jc $pid Thread.print > $D/dumps/t$i.txt 2>&1
  echo "dump $i at $(date +%T): $(grep -c 'CountryRoads-planner' $D/dumps/t$i.txt) planner threads; lastlog: $(tail -1 $WD/server.log | cut -c1-120)"
  grep -q "Done (" $WD/server.log && echo "server Done" && break
done
wait $W
grep -E "^boot|CR-LATENCY|FAIL|^total" $D/hang.out
