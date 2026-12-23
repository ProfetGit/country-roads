#!/bin/sh
# Release tests of the 26.3 jars alone: servers (fresh + restart), then a real client joining, per loader.
cd "$(dirname "$0")/../.." || exit 1
export XMX=4G NOPERKS=1 MC=26.3
W=dev/server/.work; mkdir -p $W; bad=0
run() { dev/server/loaders.sh "$1" "$2" > "$W/rel263-$1.txt" 2>&1; echo "server $1 exit $? $(grep -hE '^LOADER|^CR-HASH' "$W/rel263-$1.txt" | sort -u | tr '\n' ' ')"; }
run fabric 25631 &
run neoforge 25633 &
wait
run forge 25631 &
run quilt 25633 &
wait
for l in fabric neoforge forge; do
    python3 dev/server/join.py --mc 26.3 --loader $l --port 25651 > "$W/join263-$l.txt" 2>&1; r=$?
    [ $r = 0 ] || bad=1
    echo "join $l exit $r $(grep -E '^JOIN|^FAIL' "$W/join263-$l.txt" | tr '\n' ' ')"
done
grep -HE 'FAIL|run[12]=[1-9]' $W/rel263-*.txt $W/join263-*.txt && bad=1
exit $bad
