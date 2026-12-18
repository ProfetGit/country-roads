#!/bin/zsh
# speed (first boot: its own JFR) and village prediction under ReTerraForged, both versions
cd "${0:A:h}/../../.."
TAG=$1
for V in 263:26.3:25601 1211:1.21.1:25611; do
  A=(${(s.:.)V})
  python3 dev/server/soak.py --name rtf$A[1]$TAG-cr --profile rtf-$A[1] --jar versions/$A[2]-fabric/build/libs/countryroads-1.0.0-beta.21+$A[2]-fabric.jar \
    --port $A[3] --cpus 4-7,16-19 --jfr --jvm=-Dcountryroads.assertNoBlock=true -- chunky:160 restart chunky:320 "cmd:countryroads stats" \
    "cmd:execute positioned 0 70 0 run countryroads oraclecheck 2500" "cmd:execute positioned 1696 70 2000 run countryroads check 200"
done
