@echo off
echo Building Automated Plot Generator...

set JAVA_HOME=
set SRC_DIR=src\main\java
set BUILD_DIR=build
set LIB_DIR=lib
set PLUGINS_SRC=plugins-src
set JAR_FILE=automated-plot-generator-1.5.5.jar
set APG_DIR=APG
set APG_JRE=%APG_DIR%\jre

if exist %BUILD_DIR% rmdir /s /q %BUILD_DIR%
mkdir %BUILD_DIR%
if not exist %APG_DIR% mkdir %APG_DIR%

echo Compiling Java files...
dir /s /b %SRC_DIR%\*.java > sources.txt
javac -encoding UTF-8 --release 11 -d %BUILD_DIR% -cp ".;%LIB_DIR%\*" @sources.txt

if %ERRORLEVEL% neq 0 (
    echo Compilation failed!
    exit /b 1
)

echo Extracting libraries...
cd %BUILD_DIR%
jar xf ..\%LIB_DIR%\gson-2.10.1.jar
jar xf ..\%LIB_DIR%\flatlaf-3.5.2.jar
jar xf ..\%LIB_DIR%\jts-core-1.19.0.jar

echo Creating JAR file...
jar cfe ..\%APG_DIR%\%JAR_FILE% plotgenerator.Main -C . plotgenerator -C . com -C . org -C . META-INF

cd ..

if exist %PLUGINS_SRC% (
    call build-plugins.bat
    if %ERRORLEVEL% neq 0 (
        echo Plugin build failed, continuing with main jar only.
    )
)

echo Creating custom JRE for APG (jlink)...
if exist %APG_JRE% rmdir /s /q %APG_JRE%
jlink --add-modules java.base,java.desktop,java.management,java.sql ^
  --strip-debug --no-header-files --no-man-pages --compress=2 ^
  --output %APG_JRE%
if %ERRORLEVEL% neq 0 (
    echo jlink failed! APG will not have a bundled JRE.
    exit /b 1
)

echo Assembling APG distribution...
if not exist %APG_DIR%\docs mkdir %APG_DIR%\docs
copy /y docs\plugin-development.md %APG_DIR%\docs\ >nul
if exist docs\APG-distribution-README.md copy /y docs\APG-distribution-README.md %APG_DIR%\README.md >nul
if exist %PLUGINS_SRC% (
    if exist %APG_DIR%\%PLUGINS_SRC% rmdir /s /q %APG_DIR%\%PLUGINS_SRC%
    xcopy /e /i /q /y %PLUGINS_SRC% %APG_DIR%\%PLUGINS_SRC%\ >nul
)

(
echo @echo off
echo setlocal
echo set "APG_DIR=%%~dp0"
echo if exist "%%APG_DIR%%jre\bin\javaw.exe" (
echo     start "" "%%APG_DIR%%jre\bin\javaw.exe" -Xms64m -Xmx1400m -XX:+UseSerialGC -jar "%%APG_DIR%%automated-plot-generator-1.5.5.jar" %%*
echo ^) else (
echo     start "" javaw -Xms64m -Xmx1400m -XX:+UseSerialGC -jar "%%APG_DIR%%automated-plot-generator-1.5.5.jar" %%*
echo ^)
echo endlocal
) > %APG_DIR%\run.bat

(
echo #!/bin/sh
echo DIR="$(cd "$(dirname "$0")" ^&^& pwd)"
echo if [ -x "$DIR/jre/bin/java" ]; then
echo     JAVA="$DIR/jre/bin/java"
echo else
echo     JAVA=java
echo fi
echo exec "$JAVA" -Xms64m -Xmx1400m -XX:+UseSerialGC -jar "$DIR/automated-plot-generator-1.5.5.jar" "$@"
) > %APG_DIR%\run.sh

echo Build complete: %APG_DIR%\%JAR_FILE%
echo To run: %APG_DIR%\run.bat
