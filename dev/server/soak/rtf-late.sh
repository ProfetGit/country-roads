#!/bin/zsh
# pregenerate, wait for the late roads, restart, pregenerate further, then check the roads
cd "${0:A:h}/../../.."
for V in 263:26.3:25601 1211:1.21.1:25611; do
  A=(${(s.:.)V})
  python3 dev/server/soak.py --name rtf${A[1]}-late --profile rtf-${A[1]} --jar versions/${A[2]}-fabric/build/libs/countryroads-1.0.0-beta.20+${A[2]}-fabric.jar \
    --port ${A[3]} --cpus 4-7,16-19 --jvm=-Dcountryroads.assertNoBlock=true -- chunky:160 "cmd:countryroads stats" "cmd:countryroads stats" restart chunky:320 "cmd:countryroads stats" "cmd:countryroads stats" \
    "cmd:execute positioned 0 70 0 run countryroads check 300"
done
