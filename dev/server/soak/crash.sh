#!/bin/zsh
# crash in the middle of work (worst case: every road late), resume, check twice
cd "${0:A:h}/../../.."
C="cmd:execute positioned -120 70 1916 run countryroads check 300"
python3 dev/server/soak.py --name crash-tt --profile tt-c2me-263 --jar versions/26.3-fabric/build/libs/countryroads-1.0.0-beta.21+26.3-fabric.jar --port 25691 \
  --jvm=-Dcountryroads.planPatienceMs=1 --jvm=-Dcountryroads.assertNoBlock=true -- chunky:240@-120,1916 kill chunky:320@-120,1916 "cmd:forceload add -420 1616 -221 1815" "cmd:forceload add -420 1816 -221 2015" "cmd:forceload add -420 2016 -221 2215" "cmd:forceload add -220 1616 -21 1815" "cmd:forceload add -220 1816 -21 2015" "cmd:forceload add -220 2016 -21 2215" "cmd:forceload add -20 1616 179 1815" "cmd:forceload add -20 1816 179 2015" "cmd:forceload add -20 2016 179 2215" "cmd:countryroads idle" "cmd:countryroads retrostats" "cmd:countryroads stats" "$C" > /dev/null 2>&1
grep -h "CR-CHECK\|CR-STATS" dev/server/.work/soak-crash-tt/server.log | sed 's/.*\]: //' | grep -v "^System" | uniq | grep -o "CR-CHECK [A-Z]*\|waitingDeferred=[0-9]*\|painted=[0-9]*\|roadColumns=[0-9]*\|bad=[0-9]*\|floatingLeaves=[0-9]*" | tr '\n' ' '; echo
