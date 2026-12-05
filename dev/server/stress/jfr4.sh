#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
D="$(cd "$(dirname "$0")" && pwd)"
F=dev/compat/jars/1.20.1-forge
NEW=forge-1.20.1/build/libs/countryroads-1.0.0-beta.8+1.20.1-forge.jar
T=($F/Terralith_*.jar $F/tectonic-*.jar $F/lithostitched-*.jar)
python3 dev/server/wg.py --mc 1.20.1 --loader forge --seed 12345 --port 25655 --xmx 8G --name jfr4 --no-mod --wait 1 --mods $T > /dev/null 2>&1
rm -f $D/t4.jfr
python3 $D/wglong.py --mc 1.20.1 --loader forge --seed 12345 --port 25655 --xmx 8G --timeout 1500 --name jfr4 --keep --jar $NEW --jvm=-Dcountryroads.tracePlans=true --jvm=-XX:FlightRecorderOptions:stackdepth=1024 --jvm=-XX:StartFlightRecording=filename=$D/t4.jfr,settings=profile --mods $T -- "execute positioned 8000 70 0 run countryroads latency 2" 2>&1 | grep -E "^boot|CR-LATENCY|FAIL" | cut -c1-200
ls -la $D/t4.jfr
