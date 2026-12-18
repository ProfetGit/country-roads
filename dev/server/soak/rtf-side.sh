#!/bin/zsh
# 1) exact village rule on: oraclecheck and boot cost  2) no-mod profile with JFR, to compare ReTerraForged's own work
cd "${0:A:h}/../../.."
python3 dev/server/soak.py --name rtf263-exact --profile rtf-263 --jar versions/26.3-fabric/build/libs/countryroads-1.0.0-beta.20+26.3-fabric.jar --port 25601 --cpus 4-7,16-19 \
  --jvm=-Dcountryroads.rtfExactVillages=true -- chunky:160 "cmd:execute positioned -120 70 1916 run countryroads oraclecheck 2500"
python3 dev/server/soak.py --name rtf263-nomod-jfr --profile rtf-263 --no-mod --port 25611 --cpus 4-7,16-19 --jfr -- chunky:160 restart chunky:320
