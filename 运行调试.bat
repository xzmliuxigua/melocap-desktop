@echo off
setlocal
title LiveRec Desktop Dev Runner

cd /d "%~dp0"

set "JAVA_HOME=E:\AI\toolchain\jdk"
echo [INFO] Starting LiveRec Desktop in dev mode...
call "%~dp0gradlew.bat" run
endlocal
exit /b 0