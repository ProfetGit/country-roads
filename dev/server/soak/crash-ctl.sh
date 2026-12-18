#!/bin/zsh
cd "${0:A:h}/../../.."
NEW="$PWD/versions/26.3-fabric/build/libs/countryroads-1.0.0-beta.21+26.3-fabric.jar"
OLD="$PWD/../.cr-b8/dist/countryroads-1.0.0-beta.19+26.3-fabric.jar"
S=(chunky:320@-120,1916 "cmd:countryroads stats" "cmd:execute positioned -120 70 1916 run countryroads check 300")
run() { python3 dev/server/soak.py --name ctl-$1 --profile tt-c2me-263 --jar $2 --port 25691 "${@:3}" -- $S > /dev/null 2>&1
  echo "== $1"; grep -h "CR-CHECK" dev/server/.work/soak-ctl-$1/server.log | head -1 | grep -o "CR-CHECK [A-Z]*\|roadColumns=[0-9]*\|bad=[0-9]*\|floatingLeaves=[0-9]*" | tr '\n' ' '; echo; }
run clean-new $NEW
run clean-old $OLD
run forced-new $NEW --jvm=-Dcountryroads.planPatienceMs=1
