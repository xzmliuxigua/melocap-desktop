@echo off
setlocal
title MeloCap Desktop Builder

cd /d "%~dp0"

set "JAVA_HOME=E:\AI\toolchain\jdk"
echo [INFO] Building MeloCap Desktop UberJar and Headless Daemon...
call "%~dp0gradlew.bat" :app:packageUberJarForCurrentOS :daemon-headless:daemonFatJar :daemon-headless:buildDaemonRuntime --console=plain
if errorlevel 1 (
    echo [ERROR] Build failed with code %ERRORLEVEL%!
    pause
    exit /b 1
) else (
    echo [SUCCESS] Build completed!
    echo   UI JAR: app\build\compose\jars\MeloCap-windows-x64-2.0.jar
    echo   Daemon JAR: daemon-headless\build\dist\melocap-daemon.jar
    echo   Daemon JRE: daemon-headless\build\daemon-runtime
)
pause
endlocal
exit /b 0
