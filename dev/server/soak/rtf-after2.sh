#!/bin/zsh
# with-mod runs only, one after the other on the same cores as before; oraclecheck for village prediction
cd "${0:A:h}/../../.."
for V in 263:26.3:25601 1211:1.21.1:25611; do
  A=(${(s.:.)V})
  python3 dev/server/soak.py --name rtf${A[1]}c-cr --profile rtf-${A[1]} --jar versions/${A[2]}-fabric/build/libs/countryroads-1.0.0-beta.20+${A[2]}-fabric.jar \
    --port ${A[3]} --cpus 4-7,16-19 --jfr --jvm=-Dcountryroads.assertNoBlock=true -- chunky:160 "cmd:countryroads stats" restart chunky:320 "cmd:countryroads stats" \
    "cmd:execute positioned 0 70 0 run countryroads oraclecheck 2500" "cmd:execute positioned -120 70 1916 run countryroads oraclecheck 2500"
done
