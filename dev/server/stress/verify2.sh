#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
./gradlew -q :26.3-fabric:build :26.3-neoforge:build :26.3-forge:build :26.2-fabric:build :1.21.11-fabric:build :1.21.1-fabric:build :26.1.2-forge:build 2>&1 | grep -v -E "^Note|Maven" | tail -3
S=dev/server/stress
F=dev/compat/jars/1.20.1-forge
NEW=${NEW:-$S/jars/fh1.jar}
MODS=($F/Terralith_*.jar $F/tectonic-*.jar $F/BiomesOPlenty-*.jar $F/TerraBlender-*.jar $F/GlitchCore-*.jar $F/repurposed_structures-*.jar $F/dungeons-and-taverns-*.jar $F/Towns-and-Towers-*.jar $F/cristellib-*.jar $F/lithostitched-*.jar)
P="execute positioned -120 70 1916 run countryroads"
echo "### road hash 1.20.1 forge vanilla (beta.7: d2c1a1360f6458aa)"
python3 dev/server/wg.py --mc 1.20.1 --loader forge --seed 12345 --port 25663 --xmx 6G --timeout 1800 --name vh-1201 --jar $NEW -- "$P check 300" 2>&1 | grep -E "CR-HASH|CR-CHECK (PASS|FAIL)" | cut -c1-90
echo "### road hash 26.3/26.2/1.21.11 fabric (expect eb4a471b8eca67ad)"
for mc in 26.3 26.2 1.21.11 1.21.1; do python3 dev/server/wg.py --mc $mc --seed 12345 --port 25663 --xmx 6G --timeout 1800 --name vh-$mc -- "$P check 300" 2>&1 | grep -E "CR-HASH|CR-CHECK (PASS|FAIL)" | cut -c1-90; done
echo "### loaders 26.3 neoforge + forge"
for ml in 26.3:neoforge 26.3:forge 1.21.1:neoforge 26.1.2:forge; do echo "-- $ml"; MC=${ml%%:*} dev/server/loaders.sh ${ml##*:} 25664 2>&1 | grep -E "^LOADER|CR-HASH|CR-CHECK (PASS|FAIL)" | cut -c1-120; done
echo "### world create, 1.20.1 forge 10 mods (beta.7: 919 s; no CR 75 s; batch only 890 s; part 1 629 s; part 2 394-426 s)"
python3 $S/wglong.py --mc 1.20.1 --loader forge --seed 12345 --port 25663 --xmx 8G --timeout 1800 --name vw4-1201 --jar $NEW --mods $MODS -- "execute positioned 8000 70 0 run countryroads latency 4" 2>&1 | grep -E "^boot|CR-LATENCY|FAIL" | cut -c1-200
