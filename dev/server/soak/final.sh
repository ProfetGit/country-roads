#!/bin/zsh
cd "${0:A:h}/../../.."
./gradlew -q :26.3-fabric:test 2>&1 | grep -v "^Note\|Maven" | tail -5; echo "unit tests exit $pipestatus[1]"
dev/server/soak/rtf-full.sh f
python3 dev/server/soak.py --name final-vanilla --profile vanilla-263 --jar versions/26.3-fabric/build/libs/countryroads-1.0.0-beta.21+26.3-fabric.jar --port 25661 --cpus 4-7,16-19 -- chunky:320@-120,1916 restart chunky:480@-120,1916 > /dev/null 2>&1
python3 dev/server/soak.py --compare m-vanilla-263-nocr m-vanilla-263-old final-vanilla | grep "^TOTAL"
