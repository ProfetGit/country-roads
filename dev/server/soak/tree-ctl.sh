#!/bin/zsh
cd "${0:A:h}/../../.."
S=("cmd:execute positioned 1780 70 2074 run countryroads check 60")
python3 dev/server/soak.py --name tree-nopaint --profile rtf-263 --jar versions/26.3-fabric/build/libs/countryroads-1.0.0-beta.20+26.3-fabric.jar --port 25671 --jvm=-Dcountryroads.noPaint=true -- $S
python3 dev/server/soak.py --name tree-new --profile rtf-263 --jar versions/26.3-fabric/build/libs/countryroads-1.0.0-beta.20+26.3-fabric.jar --port 25671 -- $S
python3 dev/server/soak.py --name tree-old --profile rtf-263 --jar "$PWD/../.cr-b8/dist/countryroads-1.0.0-beta.19+26.3-fabric.jar" --port 25671 -- $S
for n in nopaint new old; do echo "== $n"; grep -h "CR-CHECK" dev/server/.work/soak-tree-$n/server.log | head -1 | sed 's/.*CR-CHECK/CR-CHECK/' | grep -o "CR-CHECK [A-Z]*\|roadColumns=[0-9]*\|floatingTrees=[0-9]*\|floatingLeaves=[0-9]*"; done
