#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p build
javac --release 11 -Xlint:all -d build src/*.java test/*.java
