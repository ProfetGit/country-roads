#!/bin/zsh
cd "${0:A:h}/../../.."
P="execute positioned -120 70 1916 run countryroads"
for i in 1 2 3; do
  python3 dev/server/wg.py --seed 12345 --name stk --port 25721 --xmx 6G --timeout 2400 -- "countryroads staketest -400 2200 warm" > /dev/null 2>&1
  echo "run $i: $(grep -h 'CR-STAKE PASS\|CR-STAKE FAIL\|CR-STAKE-WINNER' dev/server/.work/stk/server.log | sed 's/.*CR-/CR-/' | grep -o 'cells=[0-9]*\|journal=[0-9]*\|CR-STAKE-WINNER.\{0,120\}' | sort -u | tr '\n' ' ')"
done
