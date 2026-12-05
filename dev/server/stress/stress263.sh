#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
J=dev/compat/jars
ALL=($J/BiomesOPlenty-*.jar $J/TerraBlender-*.jar $J/GlitchCore-*.jar $J/Terralith_*.jar $J/lithostitched-*.jar $J/tectonic-*.jar $J/Geophilic_*.jar $J/dungeons-and-taverns-*.jar $J/t_and_t-*.jar $J/cristellib-*.jar $J/cloth-config-*.jar $J/repurposed_structures-*.jar $J/midnightlib-*.jar)
LAT=("execute positioned 8000 70 0 run countryroads latency 4" "execute positioned -6000 70 6000 run countryroads latency 4" "execute positioned 2000 70 -9000 run countryroads latency 4")
run() { echo "=== $1"; shift; python3 dev/server/wg.py --seed 12345 --port 25651 --xmx 8G --timeout 1800 "$@" 2>&1 | grep -E "^boot|CR-LATENCY|^total|Exception|FAIL|^no " | cut -c1-220; }
run "vanilla + CR" --name st-cr -- "${LAT[@]}"
run "mods + CR" --name st-modscr --jvm=-Dcountryroads.tracePlans=true --mods $ALL -- "${LAT[@]}"
grep -h "CR-PLANTIME" dev/server/.work/st-modscr/server.log 2>/dev/null | awk '{for(i=1;i<=NF;i++){if($i~/^runMs=/){sub("runMs=","",$i);sub("ms","",$i);r+=$i;n++; if($i>m)m=$i}}} END{print "plans",n,"runMs total",r,"max",m}'
