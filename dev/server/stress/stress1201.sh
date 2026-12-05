#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
J=dev/compat/jars/1.20.1-forge
CR=forge-1.20.1/build/libs/countryroads-1.0.0-beta.7+1.20.1-forge.jar
MODS=($J/Terralith_*.jar $J/tectonic-*.jar $J/BiomesOPlenty-*.jar $J/TerraBlender-*.jar $J/GlitchCore-*.jar $J/repurposed_structures-*.jar $J/dungeons-and-taverns-*.jar $J/Towns-and-Towers-*.jar $J/cristellib-*.jar $J/lithostitched-*.jar)
LAT=("execute positioned 8000 70 0 run countryroads latency 4" "execute positioned -6000 70 6000 run countryroads latency 4" "execute positioned 2000 70 -9000 run countryroads latency 4")
run() { echo "=== $1"; shift; python3 dev/server/wg.py --mc 1.20.1 --loader forge --seed 12345 --port 25653 --xmx 8G --timeout 2400 "$@" 2>&1 | grep -E "^boot|CR-LATENCY|^total|Exception|FAIL|Error|^no " | cut -c1-220; }
run "1.20.1 forge vanilla, no CR" --name s1-van --no-mod --wait 5
run "1.20.1 forge vanilla + CR" --name s1-cr --jar $CR -- "${LAT[@]}"
run "1.20.1 forge mods, no CR" --name s1-mods --no-mod --wait 5 --mods $MODS
run "1.20.1 forge mods + CR" --name s1-modscr --jar $CR --jvm=-Dcountryroads.tracePlans=true --mods $MODS -- "${LAT[@]}"
