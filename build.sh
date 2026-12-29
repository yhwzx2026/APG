#!/bin/bash
echo Building Automated Plot Generator...

set -e

SRC_DIR=src/main/java
BUILD_DIR=build
LIB_DIR=lib
PLUGINS_SRC=plugins-src
JAR_FILE=automated-plot-generator-1.5.5.jar
APG_DIR=APG
APG_JRE=$APG_DIR/jre

rm -rf $BUILD_DIR
mkdir -p $BUILD_DIR $APG_DIR

echo Compiling Java files...
find $SRC_DIR -name "*.java" > sources.txt
javac -encoding UTF-8 --release 11 -d $BUILD_DIR -cp ".:$LIB_DIR/*" @sources.txt

echo Extracting libraries...
cd $BUILD_DIR
jar xf ../$LIB_DIR/gson-2.10.1.jar
jar xf ../$LIB_DIR/flatlaf-3.5.2.jar
jar xf ../$LIB_DIR/jts-core-1.19.0.jar

echo Creating JAR file...
jar cfe ../$APG_DIR/$JAR_FILE plotgenerator.Main -C . plotgenerator -C . com -C . org -C . META-INF

cd ..

if [ -d "$PLUGINS_SRC" ]; then
    echo "Building plugins..."
    for plugin_dir in "$PLUGINS_SRC"/*/; do
        [ -d "$plugin_dir" ] || continue
        name=$(basename "$plugin_dir")
        src="$plugin_dir/src/main/java"
        res="$plugin_dir/src/main/resources"
        out="$APG_DIR/plugins/$name"
        [ -d "$src" ] || { echo "[build-plugins] $name: no src/main/java, skipped."; continue; }

        rm -rf "$out"
        mkdir -p "$out"
        echo "[build-plugins] Compiling $name..."
        find "$src" -name "*.java" > "$out/sources.txt"
        javac -encoding UTF-8 --release 11 -d "$out" \
            -cp ".:$APG_DIR/$JAR_FILE:$LIB_DIR/*" "@$out/sources.txt"
        rm -f "$out/sources.txt"
        if [ -d "$res" ]; then
            cp -r "$res/." "$out/"
        fi
        echo "[build-plugins] Packaging $name.jar..."
        jar cf "$APG_DIR/plugins/$name.jar" -C "$out" .
        rm -rf "$out"
        echo "[build-plugins] Done: $APG_DIR/plugins/$name.jar"
    done
fi

echo "Creating custom JRE for APG (jlink)..."
rm -rf "$APG_JRE"
jlink --add-modules java.base,java.desktop,java.management,java.sql \
    --strip-debug --no-header-files --no-man-pages --compress=2 \
    --output "$APG_JRE"

echo "Assembling APG distribution..."
mkdir -p "$APG_DIR/docs"
cp docs/plugin-development.md "$APG_DIR/docs/"
if [ -f docs/APG-distribution-README.md ]; then
    cp docs/APG-distribution-README.md "$APG_DIR/README.md"
fi
if [ -d "$PLUGINS_SRC" ]; then
    rm -rf "$APG_DIR/$PLUGINS_SRC"
    cp -r "$PLUGINS_SRC" "$APG_DIR/$PLUGINS_SRC"
fi

cat > "$APG_DIR/run.sh" <<'RUNSH'
#!/bin/sh
DIR="$(cd "$(dirname "$0")" && pwd)"
if [ -x "$DIR/jre/bin/java" ]; then
    JAVA="$DIR/jre/bin/java"
else
    JAVA=java
fi
exec "$JAVA" -Xms64m -Xmx1400m -XX:+UseSerialGC -jar "$DIR/automated-plot-generator-1.5.5.jar" "$@"
RUNSH
chmod +x "$APG_DIR/run.sh"

cat > "$APG_DIR/run.bat" <<'RUNBAT'
@echo off
setlocal
set "APG_DIR=%~dp0"
if exist "%APG_DIR%jre\bin\javaw.exe" (
    start "" "%APG_DIR%jre\bin\javaw.exe" -Xms64m -Xmx1400m -XX:+UseSerialGC -jar "%APG_DIR%automated-plot-generator-1.5.5.jar" %*
) else (
    start "" javaw -Xms64m -Xmx1400m -XX:+UseSerialGC -jar "%APG_DIR%automated-plot-generator-1.5.5.jar" %*
)
endlocal
RUNBAT

echo "Build complete: $APG_DIR/$JAR_FILE"
echo "To run: $APG_DIR/run.sh"
