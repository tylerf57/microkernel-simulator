#!/bin/sh
set -eu
cd "$(dirname "$0")"
sh ./build.sh
if [ "${1:-}" = "--test" ]; then
    java -cp build MicrokernelTests
    java -cp build Part3Tests
    java -cp build Part4Tests
    java -cp build Part5Tests
    exec java -Dmk.policy=LRU -cp build Part5Tests
fi
exec java -cp build Main "$@"
