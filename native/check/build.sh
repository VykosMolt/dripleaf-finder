#!/bin/bash
# build.sh <26.2|26.3> : builds the check mod into $LAB/check-<version>.jar
# $LAB/libs-<version> holds the unpacked Mojang server jar, $LAB/lib Fabric Loader and its libraries.
set -euo pipefail
cd "$(dirname "$0")"
LAB=${LAB:-/var/tmp/dripleaf-lab}; V=${1:-26.2}
compat=../../src/era/search-$V/main/dripleaffinder/SearchCompat.java; [ -f "$compat" ] || compat=../../src/core/dripleaffinder/SearchCompat.java
out=$(mktemp -d); trap 'rm -r "$out"' EXIT
javac -nowarn --release 25 -cp "$(find -L "$LAB/libs-$V" "$LAB/lib" -name '*.jar' | paste -sd:)" -d "$out" \
  src/Checker.java ../../src/era/fast-26/main/dripleaffinder/*.java ../../src/core/dripleaffinder/{Searcher,Splice,WorldCompat}.java \
  ../../src/era/chunk-1.21.11/main/dripleaffinder/SpawnCompat.java "$compat"
echo '{"schemaVersion":1,"id":"dripleaf-finder","version":"0.0.0+check","name":"Dripleaf check","environment":"*","entrypoints":{"main":["dripleaffinder.Checker"]}}' >"$out/fabric.mod.json"
rm -f "$LAB/check-$V.jar"
(cd "$out" && zip -qr "$LAB/check-$V.jar" .)
