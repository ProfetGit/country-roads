#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
D="$(cd "$(dirname "$0")" && pwd)"
F=dev/compat/jars/1.20.1-forge
OLD=forge-1.20.1/build/libs/countryroads-1.0.0-beta.7+1.20.1-forge.jar
NEW=forge-1.20.1/build/libs/countryroads-1.0.0-beta.8+1.20.1-forge.jar
T=($F/Terralith_*.jar $F/tectonic-*.jar $F/lithostitched-*.jar)
for tag in old new; do
  jar=$OLD; [[ $tag == new ]] && jar=$NEW
  python3 dev/server/wg.py --mc 1.20.1 --loader forge --seed 12345 --port 25655 --xmx 8G --name ab-$tag --no-mod --wait 1 --mods $T > /dev/null 2>&1
  echo "=== $tag"
  python3 $D/wglong.py --mc 1.20.1 --loader forge --seed 12345 --port 25655 --xmx 8G --timeout 1500 --name ab-$tag --keep --jar $jar --jvm=-Dcountryroads.tracePlans=true --mods $T -- "execute positioned 8000 70 0 run countryroads latency 2" 2>&1 | grep -E "^boot|CR-LATENCY|FAIL" | cut -c1-200
  grep -h CR-PLANTIME dev/server/.work/ab-$tag/server.log | grep -o -E "(len|runMs)=[0-9]+" | awk -F= '{s[$1]+=$2; n[$1]++; if($2>m[$1])m[$1]=$2} END{for(k in s) printf "%s n=%d sum=%d max=%d\n", k, n[k], s[k], m[k]}'
done
