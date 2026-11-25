@echo off
setlocal
title MeloCap Desktop Dev Runner

cd /d "%~dp0"

set "JAVA_HOME=E:\AI\toolchain\jdk"
echo [INFO] Starting MeloCap Desktop in dev mode...
call "%~dp0gradlew.bat" run
endlocal
exit /b 0