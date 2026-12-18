#!/bin/zsh
cd "${0:A:h}/../../.."
for i in 1 2 3; do
  python3 dev/server/soak.py --name stk-old --profile vanilla-263 --jar "$PWD/../.cr-b8/dist/countryroads-1.0.0-beta.19+26.3-fabric.jar" --port 25731 -- "cmd:countryroads staketest -400 2200 warm" > /dev/null 2>&1
  echo "run $i: $(grep -h 'CR-STAKE PASS\|CR-STAKE FAIL' dev/server/.work/soak-stk-old/server.log | sed 's/.*CR-/CR-/' | grep -o 'cells=[0-9]*\|journal=[0-9]*' | sort -u | tr '\n' ' ')"
done
