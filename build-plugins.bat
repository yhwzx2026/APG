@echo off
setlocal enabledelayedexpansion

echo Building plugins...

set PLUGINS_SRC=plugins-src
set PLUGINS_OUT=APG\plugins
set MAIN_JAR=APG\automated-plot-generator-1.5.5.jar
set LIB_DIR=lib

if not exist %MAIN_JAR% (
    echo [build-plugins] Main jar not found: %MAIN_JAR%
    echo [build-plugins] Run build.bat first.
    exit /b 1
)

if "%~1" neq "" (
    set TARGET=%~1
    if not exist %PLUGINS_SRC%\!TARGET! (
        echo [build-plugins] Plugin not found: %PLUGINS_SRC%\!TARGET!
        exit /b 1
    )
    call :buildPlugin !TARGET!
    if !ERRORLEVEL! neq 0 (
        echo [build-plugins] Failed: !TARGET!
        exit /b 1
    )
    goto :done
)

if not exist %PLUGINS_SRC% (
    echo [build-plugins] No %PLUGINS_SRC% directory, nothing to build.
    goto :done
)

set FAILURE=0
for /d %%D in (%PLUGINS_SRC%\*) do (
    call :buildPlugin "%%~nxD"
    if !ERRORLEVEL! neq 0 (
        set FAILURE=1
    )
)
if %FAILURE% neq 0 (
    echo [build-plugins] Some plugins failed to build.
    exit /b 1
)
goto :done

:buildPlugin
set NAME=%~1
set SRC=%PLUGINS_SRC%\%NAME%\src\main\java
set RES=%PLUGINS_SRC%\%NAME%\src\main\resources
set OUT=%PLUGINS_OUT%\%NAME%

if not exist %SRC% (
    echo [build-plugins] %NAME%: no src\main\java, skipped.
    exit /b 0
)

if exist %OUT% rmdir /s /q %OUT%
mkdir %OUT% 2>nul

echo [build-plugins] Compiling %NAME%...
dir /s /b %SRC%\*.java > %OUT%\sources.txt 2>nul
javac -encoding UTF-8 --release 11 -d %OUT% -cp ".;%MAIN_JAR%;%LIB_DIR%\*" @%OUT%\sources.txt
if !ERRORLEVEL! neq 0 (
    echo [build-plugins] %NAME%: compilation failed!
    exit /b 1
)
del %OUT%\sources.txt 2>nul

if exist %RES% (
    xcopy /e /i /q /y %RES% %OUT%\ >nul
)

echo [build-plugins] Packaging %NAME%.jar...
jar cf %PLUGINS_OUT%\%NAME%.jar -C %OUT% .

rmdir /s /q %OUT%
echo [build-plugins] Done: %PLUGINS_OUT%\%NAME%.jar
exit /b 0

:done
echo Plugins build complete.
endlocal
