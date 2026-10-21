@echo off
setlocal
title LiveRec Desktop Builder

cd /d "%~dp0"

set "JAVA_HOME=E:\AI\toolchain\jdk"
echo [INFO] Building LiveRec Desktop UberJar...
call "%~dp0gradlew.bat" packageUberJarForCurrentOS
if errorlevel 1 (
    echo [ERROR] Build failed with code %ERRORLEVEL%!
    pause
    exit /b 1
) else (
    echo [SUCCESS] Build completed! JAR located at app\build\compose\jars\LiveRecDesktop-windows-x64-1.0.0.jar
)
pause
endlocal
exit /b 0