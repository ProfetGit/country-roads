#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
D="$(cd "$(dirname "$0")" && pwd)"
J=dev/compat/jars; F=$J/1.20.1-forge
CR1=forge-1.20.1/build/libs/countryroads-1.0.0-beta.7+1.20.1-forge.jar
M263=($J/BiomesOPlenty-*.jar $J/TerraBlender-*.jar $J/GlitchCore-*.jar $J/Terralith_*.jar $J/lithostitched-*.jar $J/tectonic-*.jar $J/Geophilic_*.jar $J/dungeons-and-taverns-*.jar $J/t_and_t-*.jar $J/cristellib-*.jar $J/cloth-config-*.jar $J/repurposed_structures-*.jar $J/midnightlib-*.jar)
M1201=($F/Terralith_*.jar $F/tectonic-*.jar $F/BiomesOPlenty-*.jar $F/TerraBlender-*.jar $F/GlitchCore-*.jar $F/repurposed_structures-*.jar $F/dungeons-and-taverns-*.jar $F/Towns-and-Towers-*.jar $F/cristellib-*.jar $F/lithostitched-*.jar)
TERR1201=($F/Terralith_*.jar $F/tectonic-*.jar $F/lithostitched-*.jar)
S="execute positioned 8000 70 0 run countryroads sample 300"
one() { local name=$1; shift; local label=$1; shift
  python3 dev/server/wg.py --seed 12345 --port 25655 --xmx 8G --name $name --no-mod --wait 1 "$@" > /dev/null 2>&1
  echo "=== $label"; python3 $D/wglong.py --seed 12345 --port 25655 --xmx 8G --timeout 900 --name $name --keep "$@" -- "$S" 2>&1 | grep -E "CR-SAMPLE|FAIL|^no " | cut -c1-200; }
one sm-263v "26.3 fabric vanilla"
one sm-263m "26.3 fabric 7 mods" --mods $M263
one sm-1201v "1.20.1 forge vanilla" --mc 1.20.1 --loader forge --jar $CR1
one sm-1201t "1.20.1 forge Terralith+Tectonic only" --mc 1.20.1 --loader forge --jar $CR1 --mods $TERR1201
one sm-1201m "1.20.1 forge 10 mods" --mc 1.20.1 --loader forge --jar $CR1 --mods $M1201
