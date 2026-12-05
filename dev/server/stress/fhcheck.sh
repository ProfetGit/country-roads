#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
D=dev/server/stress
F=dev/compat/jars/1.20.1-forge
JAR=${JAR:-$D/jars/fh1.jar}
T=($F/Terralith_*.jar $F/tectonic-*.jar $F/lithostitched-*.jar)
P="execute positioned -120 70 1916 run countryroads"
for fh in false true; do
  echo "=== fastHeights=$fh"
  rm -rf dev/server/.work/fh-$fh
  python3 $D/wglong.py --mc 1.20.1 --loader forge --seed 12345 --port 25658 --xmx 8G --timeout 1800 --name fh-$fh --jar $JAR --mods $T --jvm=-Dcountryroads.fastHeights=$fh -- "$P check 300" 2>&1 | grep -E "^boot|CR-HASH|CR-CHECK (PASS|FAIL)|FAIL" | cut -c1-120
done
JAR=$JAR NAME=cpu7 zsh $D/cpu.sh | grep -v "CPU t="
