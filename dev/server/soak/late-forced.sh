#!/bin/zsh
# worst case: no chunk waits for its road (patience 1 ms), so the late painter has to deliver all of them
cd "${0:A:h}/../../.."
for V in vanilla-263:26.3:25641 c2me-1211:1.21.1:25651; do
  A=(${(s.:.)V})
  python3 dev/server/soak.py --name late-${A[1]} --profile ${A[1]} --jar versions/${A[2]}-fabric/build/libs/countryroads-1.0.0-beta.20+${A[2]}-fabric.jar \
    --port ${A[3]} --cpus 0-3,12-15 --jvm=-Dcountryroads.planPatienceMs=1 --jvm=-Dcountryroads.assertNoBlock=true -- chunky:200@-120,1916 "cmd:countryroads stats" "cmd:countryroads stats" \
    "cmd:execute positioned -120 70 1916 run countryroads check 180"
done
