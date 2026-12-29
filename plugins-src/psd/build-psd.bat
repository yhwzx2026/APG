@echo off
setlocal
cd /d "%~dp0..\.."

if not exist APG\automated-plot-generator-1.5.5.jar (
    echo [build-psd] Main jar not found: APG\automated-plot-generator-1.5.5.jar
    echo [build-psd] Run build.bat first.
    exit /b 1
)

if exist psd-build rmdir /s /q psd-build
mkdir psd-build

javac -encoding UTF-8 --release 11 ^
  -cp "APG\automated-plot-generator-1.5.5.jar;lib\*" ^
  -d psd-build ^
  plugins-src\psd\src\main\java\plotgenerator\plugin\psd\PsdMapFormat.java ^
  plugins-src\psd\src\main\java\plotgenerator\plugin\psd\PsdReader.java ^
  plugins-src\psd\src\main\java\plotgenerator\plugin\psd\PsdMapBuilder.java

if %ERRORLEVEL% neq 0 (
    echo [build-psd] Compilation failed!
    rmdir /s /q psd-build
    exit /b 1
)

xcopy /e /i /q /y plugins-src\psd\src\main\resources psd-build\ >nul
if not exist APG\plugins mkdir APG\plugins
jar cf APG\plugins\psd.jar -C psd-build .
rmdir /s /q psd-build

echo [build-psd] Done: APG\plugins\psd.jar
endlocal
