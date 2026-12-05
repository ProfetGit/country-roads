#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
D="$(cd "$(dirname "$0")" && pwd)"
F=dev/compat/jars/1.20.1-forge
CR1=forge-1.20.1/build/libs/countryroads-1.0.0-beta.8+1.20.1-forge.jar
T=($F/Terralith_*.jar $F/tectonic-*.jar $F/lithostitched-*.jar)
rm -f $D/t3.jfr
python3 $D/wglong.py --mc 1.20.1 --loader forge --seed 12345 --port 25655 --xmx 8G --timeout 900 --name sm-1201t --keep --jar $CR1 --mods $T --jvm=-XX:FlightRecorderOptions:stackdepth=1024 --jvm=-XX:StartFlightRecording=filename=$D/t3.jfr,settings=profile -- "execute positioned 8000 70 0 run countryroads sample 300 line" "execute positioned -3000 70 4000 run countryroads sample 300 line" 2>&1 | grep -E "CR-SAMPLE|FAIL"
J=$(dirname $(readlink -f $(which java)))
ls -la $D/t3.jfr
