#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
D="$(cd "$(dirname "$0")" && pwd)"
F=dev/compat/jars/1.20.1-forge
NEW=${JAR:-forge-1.20.1/build/libs/countryroads-1.0.0-beta.8+1.20.1-forge.jar}
T=($F/Terralith_*.jar $F/tectonic-*.jar $F/lithostitched-*.jar)
N=${NAME:-cpu}
rm -rf dev/server/.work/$N
python3 dev/server/wg.py --mc 1.20.1 --loader forge --seed 12345 --port ${PORT:-25655} --xmx 8G --name $N --no-mod --wait 1 --mods $T > /dev/null 2>&1
( while sleep 20; do P=$(pgrep -f "work/$N/" | head -1); [[ -n $P ]] && echo "CPU t=$SECONDS $(ps -p $P -o %cpu=,times= ) threads_running=$(ps -L -p $P -o stat= | grep -c R) load=$(cut -d' ' -f1 /proc/loadavg)"; if [[ -n $DUMP && -n $P ]]; then mkdir -p $D/dumps/$N; jc="$(dirname $(readlink /proc/$P/exe))/jcmd"; [[ -x $jc ]] || jc=jcmd; $jc $P Thread.print > $D/dumps/$N/t$SECONDS.txt 2>&1; fi; done ) &
L=$!
python3 $D/wglong.py --mc 1.20.1 --loader forge --seed 12345 --port ${PORT:-25655} --xmx 8G --timeout 1500 --name $N --keep --jar $NEW --jvm=-Dcountryroads.tracePlans=true ${=EXTRA} --mods $T -- "execute positioned 8000 70 0 run countryroads latency 2" 2>&1 | grep -E "^boot|CR-LATENCY|FAIL" | cut -c1-200
kill $L
grep -h CR-PLANTIME dev/server/.work/$N/server.log | grep -o -E "(len|runMs)=[0-9]+" | awk -F= '{s[$1]+=$2; n[$1]++; if($2>m[$1])m[$1]=$2} END{for(k in s) printf "%s n=%d sum=%d max=%d\n", k, n[k], s[k], m[k]}'
