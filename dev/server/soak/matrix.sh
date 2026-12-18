#!/bin/zsh
# before (released beta.19) / now / no mod, one after the other on the same cores, same spot
cd "${0:A:h}/../../.."
TAG=${1:-m}
OLD="$PWD/../.cr-b8/dist"
for V in vanilla-263:26.3 c2me-263:26.3 tt-c2me-263:26.3 c2me-1211:1.21.1; do
  A=(${(s.:.)V}); P=$A[1] MC=$A[2]
  S=(chunky:320@-120,1916 restart chunky:480@-120,1916)
  run() { python3 dev/server/soak.py --name $TAG-$P-$1 --profile $P --port 25661 --cpus 4-7,16-19 "${@:2}" -- $S; }
  run nocr --no-mod > /dev/null 2>&1
  run old --jar "$OLD/countryroads-1.0.0-beta.19+$MC-fabric.jar" > /dev/null 2>&1
  run new --jar "$PWD/versions/$MC-fabric/build/libs/countryroads-1.0.0-beta.21+$MC-fabric.jar" > /dev/null 2>&1
  python3 dev/server/soak.py --compare $TAG-$P-nocr $TAG-$P-old $TAG-$P-new | grep "^runs\|TOTAL"
done
