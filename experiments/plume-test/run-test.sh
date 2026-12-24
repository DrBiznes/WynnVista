#!/bin/sh
# Runs the timing by itself in a development copy of the game, in a world it makes the first time.
# Usage: run-test.sh [width height]. More settings go in PLUME_TEST, such as "-Dplumetest.rounds=1".
# WITH_MODS names Modrinth mods to run it with, see build.gradle.
set -e
cd "$(dirname "$0")"
mkdir -p run
if [ ! -f run/options.txt ]; then
    printf 'onboardAccessibility:false\nrenderDistance:%s\nsimulationDistance:5\ntutorialStep:none\nrenderClouds:"false"\nsoundCategory_master:0.0\n' \
        "${RENDER_DISTANCE:-12}" > run/options.txt
fi
export JAVA_TOOL_OPTIONS="$JAVA_TOOL_OPTIONS -Dplumetest.prepare=true -Dplumetest.exit=true $PLUME_TEST"
exec ./gradlew --console=plain ${WITH_MODS:+"-PwithMods=$WITH_MODS"} runClient --args="--width ${1:-1512} --height ${2:-900}"
