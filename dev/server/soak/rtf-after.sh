#!/bin/zsh
cd "${0:A:h}/../../.."
S=(chunky:160 "cmd:countryroads stats" restart chunky:320 "cmd:countryroads stats")
dev/server/soak/baseline.sh rtf-263 rtf263b 25601 "$PWD/versions/26.3-fabric/build/libs/countryroads-1.0.0-beta.20+26.3-fabric.jar" $S
dev/server/soak/baseline.sh rtf-1211 rtf1211b 25611 "$PWD/versions/1.21.1-fabric/build/libs/countryroads-1.0.0-beta.20+1.21.1-fabric.jar" $S
