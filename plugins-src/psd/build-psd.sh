#!/bin/bash
set -e
cd "$(dirname "$0")/../.."

MAIN_JAR=APG/automated-plot-generator-1.5.5.jar
if [ ! -f "$MAIN_JAR" ]; then
    echo "[build-psd] Main jar not found: $MAIN_JAR (run build.sh first)"
    exit 1
fi

rm -rf psd-build
mkdir -p psd-build
javac -encoding UTF-8 --release 11 \
    -cp "$MAIN_JAR:lib/*" \
    -d psd-build \
    plugins-src/psd/src/main/java/plotgenerator/plugin/psd/*.java
cp -r plugins-src/psd/src/main/resources/. psd-build/
mkdir -p APG/plugins
jar cf APG/plugins/psd.jar -C psd-build .
rm -rf psd-build
echo "[build-psd] Done: APG/plugins/psd.jar"
