#!/bin/zsh
cd "/home/emppu/Projects/Minecraft Datapacks/mods/CountryRoads"
S=dev/server/stress
F=dev/compat/jars/1.20.1-forge
NEW=$S/jars/p3.jar
OLD=forge-1.20.1/build/libs/countryroads-1.0.0-beta.7+1.20.1-forge.jar
T=($F/Terralith_*.jar $F/tectonic-*.jar $F/lithostitched-*.jar)
DH=($F/DistantHorizons-*.jar)
rm -rf dev/server/.work/dhw
python3 $S/wglong.py --mc 1.20.1 --loader forge --seed 12345 --port 25673 --xmx 8G --timeout 1200 --name dhw --keep --jar $NEW --mods $T -- "time set day" 2>&1 | grep -E "^boot|FAIL" | cut -c1-150
W=dev/server/.work/dhw/world
ls -d $W || exit 1
for tag in new old; do
  J=$NEW; [[ $tag == old ]] && J=$OLD
  echo "=== $tag"
  python3 $S/dh_test.py --jar $J --world $W --name dh-$tag --mods $T $DH --minutes ${MIN:-10}
done
