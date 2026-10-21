@echo off
setlocal
title LiveRec Desktop

cd /d "%~dp0"

set "JAVA_HOME=E:\AI\toolchain\jdk"
set "JAVA_EXE=%JAVA_HOME%\bin\javaw.exe"
if not exist "%JAVA_EXE%" set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
if not exist "%JAVA_EXE%" set "JAVA_EXE=javaw"

set "JAR_PATH=%~dp0app\build\compose\jars\LiveRecDesktop-windows-x64-1.0.0.jar"

if not exist "%JAR_PATH%" (
    echo [INFO] Building LiveRec Desktop...
    call "%~dp0gradlew.bat" packageUberJarForCurrentOS
    if errorlevel 1 (
        echo [ERROR] Build failed!
        pause
        exit /b 1
    )
)

echo [INFO] Starting LiveRec Desktop...
start "" "%JAVA_EXE%" -jar "%JAR_PATH%"
endlocal
exit /b 0
