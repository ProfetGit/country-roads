#!/bin/zsh
# usage: baseline.sh PROFILE TAG PORT JAR|none STEP...
# runs the jar and "no mod" side by side on separate physical cores
P=$1 TAG=$2 PORT=$3 JAR=$4; shift 4
cd "${0:A:h}/../../.."
python3 dev/server/soak.py --name $TAG-nocr --profile $P --no-mod --port $PORT --cpus 0-3,12-15 -- "$@" > dev/server/.work/$TAG-nocr.out 2>&1 &
python3 dev/server/soak.py --name $TAG-cr --profile $P --jar $JAR --port $((PORT+1)) --cpus 4-7,16-19 --jfr --jvm=-Dcountryroads.assertNoBlock=true -- "$@" > dev/server/.work/$TAG-cr.out 2>&1 &
wait
cat dev/server/.work/$TAG-nocr.out dev/server/.work/$TAG-cr.out
python3 dev/server/soak.py --compare $TAG-nocr $TAG-cr
