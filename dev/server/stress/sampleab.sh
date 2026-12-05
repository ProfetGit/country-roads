#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
D=dev/server/stress
F=dev/compat/jars/1.20.1-forge
JAR=${JAR:-$D/jars/wrap1.jar}
T=($F/Terralith_*.jar $F/tectonic-*.jar $F/lithostitched-*.jar)
for mode in slow fast; do
  echo "=== $mode"
  J=(); [[ $mode == slow ]] && J=(--jvm=-Dcountryroads.slowWrap=true)
  python3 $D/wglong.py --mc 1.20.1 --loader forge --seed 12345 --port 25657 --xmx 8G --timeout 900 --name sab-1201 --jar $JAR --mods $T $J -- \
    "execute positioned 8000 70 0 run countryroads sample 300" "execute positioned 8000 70 0 run countryroads sample 300 line" \
    "execute positioned 8000 70 0 run countryroads samplecheck 2000" "execute positioned -3000 70 4000 run countryroads samplecheck 2000" 2>&1 | grep -E "CR-SAMPLE|FAIL" | cut -c1-300
done
