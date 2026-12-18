#!/bin/zsh
# every target compiles; same roads as before (regress) on the loaders that matter
cd "${0:A:h}/../../.."
echo "== compile all"; for M in 26.3 26.2 26.1.2 1.21.11 1.21.1 1.20.1; do echo "-- $M"; python3 ../../tools/Backport/port.py CountryRoads $M --compile-only 2>&1 | tail -6; done
echo "== jars"; M=~/.local/share/ModrinthApp/meta/java_versions; P="$M/zulu25.36.205-ca-jre25.0.4.1-linux_x64,$HOME/Tools/jdk21,/usr/lib/jvm/java-17-openjdk"; ./gradlew -q "-Dorg.gradle.java.installations.paths=$P" dist :1.21.1-fabric:build :1.21.1-neoforge:build :1.20.1-fabric:build -x test 2>&1 | grep -v "^Note\|Maven" | tail -5; echo "jars exit $pipestatus[1]"
M=~/.local/share/ModrinthApp/meta/java_versions; P="$M/zulu25.36.205-ca-jre25.0.4.1-linux_x64,$HOME/Tools/jdk21,/usr/lib/jvm/java-17-openjdk"
G=($HOME/.gradle/wrapper/dists/gradle-8.14*-bin/*/gradle-8.14*/bin/gradle)
for mc in 1.20.1 1.21.1; do (cd forge-$mc && JAVA_HOME=$HOME/Tools/jdk21 "${G[-1]}" --console=plain -q build "-Dorg.gradle.java.installations.paths=$HOME/Tools/jdk21" 2>&1 | tail -5) && echo "forge $mc BUILD done"; done
echo "== regress"; dev/server/regress.sh 2>&1 | grep "CR-HASH\|PASS\|FAIL" | cut -c1-200 | head -20
for V in 26.3:fabric:25701 1.21.1:neoforge:25702 1.20.1:forge:25703 1.21.1:fabric:25704; do
  A=(${(s.:.)V})
  echo "== loaders $A[1] $A[2]"; MC=$A[1] dev/server/loaders.sh $A[2] $A[3] 2>&1 | grep "CR-HASH\|FAIL\|exit" | cut -c1-200 | head -12
done
