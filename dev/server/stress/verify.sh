#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks"
python3 tools/Backport/port.py CountryRoads 1.20.1 --compile-only 2>&1 | grep -E "green|FAIL"
cd mods/CountryRoads
./gradlew -q :26.2-fabric:build :1.21.11-fabric:build 2>&1 | tail -3
S=dev/server/stress
F=dev/compat/jars/1.20.1-forge
OLD=forge-1.20.1/build/libs/countryroads-1.0.0-beta.7+1.20.1-forge.jar
NEW=forge-1.20.1/build/libs/countryroads-1.0.0-beta.8+1.20.1-forge.jar
MODS=($F/Terralith_*.jar $F/tectonic-*.jar $F/BiomesOPlenty-*.jar $F/TerraBlender-*.jar $F/GlitchCore-*.jar $F/repurposed_structures-*.jar $F/dungeons-and-taverns-*.jar $F/Towns-and-Towers-*.jar $F/cristellib-*.jar $F/lithostitched-*.jar)
P="execute positioned -120 70 1916 run countryroads"
echo "### road hash, 1.20.1 forge vanilla: old vs new"
for j in $OLD $NEW; do python3 dev/server/wg.py --mc 1.20.1 --loader forge --seed 12345 --port 25663 --xmx 6G --timeout 1800 --name vh-1201 --jar $j -- "$P check 300" 2>&1 | grep -E "CR-HASH|CR-CHECK (PASS|FAIL)" | cut -c1-90; done
echo "### road hash, 26.2 fabric + 1.21.11 fabric (expect eb4a471b8eca67ad)"
for mc in 26.2 1.21.11; do python3 dev/server/wg.py --mc $mc --seed 12345 --port 25663 --xmx 6G --timeout 1800 --name vh-$mc -- "$P check 300" 2>&1 | grep -E "CR-HASH|CR-CHECK (PASS|FAIL)" | cut -c1-90; done
echo "### A/B plans, 1.20.1 Terralith+Tectonic"
zsh $S/ab.sh
echo "### world create, 1.20.1 forge 10 mods + new CR (before: 919 s; no CR 75 s)"
python3 $S/wglong.py --mc 1.20.1 --loader forge --seed 12345 --port 25663 --xmx 8G --timeout 1800 --name vw-1201 --jar $NEW --mods $MODS -- "execute positioned 8000 70 0 run countryroads latency 4" "execute positioned -6000 70 6000 run countryroads latency 4" 2>&1 | grep -E "^boot|CR-LATENCY|FAIL" | cut -c1-200
