#!/bin/sh
# Builds slabtest.jar (26.3 Fabric) next to this script; test-only stand-in for Countered's Terrain Slabs.
set -e
cd "$(dirname "$0")"
MC=$HOME/.gradle/caches/fabric-loom/26.3/minecraft-merged.jar
FL=$(ls $HOME/Documents/curseforge/minecraft/Install/libraries/net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar)
DFU=$HOME/.gradle/caches/minecraftforge/forgegradle/mavenizer/caches/maven/mojang/com/mojang/datafixerupper/9.0.19/datafixerupper-9.0.19.jar
rm -rf out && mkdir -p out/classes
javac --release 25 -nowarn -proc:none -cp "$MC:$FL:$DFU" -d out/classes src/slabtest/*.java
cp -r res/* out/classes/
(cd out/classes && jar cf ../../slabtest.jar .)
echo built slabtest.jar
