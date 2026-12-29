@echo off
setlocal
title 西瓜录制 MeloCap

cd /d "%~dp0"

set "JAVA_HOME=E:\AI\toolchain\jdk"
set "JAVA_EXE=%JAVA_HOME%\bin\javaw.exe"
if not exist "%JAVA_EXE%" set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
if not exist "%JAVA_EXE%" set "JAVA_EXE=javaw"

set "JAR_PATH=%~dp0app\build\compose\jars\MeloCap-windows-x64-1.0.0.jar"

if not exist "%JAR_PATH%" (
    echo [INFO] Building MeloCap Desktop...
    call "%~dp0gradlew.bat" packageUberJarForCurrentOS
    if errorlevel 1 (
        echo [ERROR] Build failed!
        pause
        exit /b 1
    )
)

set "RUN_DIR=%~dp0build\runtime"
if not exist "%RUN_DIR%" mkdir "%RUN_DIR%"
for %%I in ("%JAR_PATH%") do (
    set "JAR_SIZE=%%~zI"
    set "JAR_TIME=%%~tI"
)
set "JAR_STAMP=%JAR_SIZE%-%JAR_TIME%"
set "JAR_STAMP=%JAR_STAMP:/=%"
set "JAR_STAMP=%JAR_STAMP:-=%"
set "JAR_STAMP=%JAR_STAMP::=%"
set "JAR_STAMP=%JAR_STAMP: =%"
set "JAR_STAMP=%JAR_STAMP:.=%"
set "RUN_JAR=%RUN_DIR%\MeloCap-%JAR_STAMP%.jar"

if not exist "%RUN_JAR%" (
    copy /y "%JAR_PATH%" "%RUN_JAR%.tmp" >nul
    if errorlevel 1 (
        set "RUN_JAR=%JAR_PATH%"
    ) else (
        move /y "%RUN_JAR%.tmp" "%RUN_JAR%" >nul
    )
)

for %%F in ("%RUN_DIR%\MeloCap-*.jar" "%RUN_DIR%\LiveRecDesktop-*.jar") do (
    if /i not "%%~fF"=="%RUN_JAR%" del /f /q "%%~fF" >nul 2>&1
)

set "MPV_OPT="
if exist "%~dp0packaging\libmpv\libmpv-2.dll" (
    set "MPV_OPT=-Dmelocap.libmpv=%~dp0packaging\libmpv\libmpv-2.dll"
) else if exist "E:\AI\toolchain\libmpv\libmpv-2.dll" (
    set "MPV_OPT=-Dmelocap.libmpv=E:\AI\toolchain\libmpv\libmpv-2.dll"
)

set "SHERPA_OPT="
if exist "%~dp0packaging\sherpa-onnx" (
    set "SHERPA_OPT=-Dmelocap.subtitleRuntime=%~dp0packaging\sherpa-onnx"
) else if exist "E:\AI\toolchain\sherpa-onnx" (
    set "SHERPA_OPT=-Dmelocap.subtitleRuntime=E:\AI\toolchain\sherpa-onnx"
)

set "JVM_GC_OPTS=-XX:+IgnoreUnrecognizedVMOptions -XX:+UseZGC -XX:+ZGenerational -Xms64m -Xmx768m -XX:SoftMaxHeapSize=256m -XX:ZUncommitDelay=15 -XX:MaxDirectMemorySize=1024m"
echo [INFO] Starting MeloCap Desktop...
if defined MPV_OPT (
    if defined SHERPA_OPT (
        start "" "%JAVA_EXE%" %JVM_GC_OPTS% "%MPV_OPT%" "%SHERPA_OPT%" -jar "%RUN_JAR%"
    ) else (
        start "" "%JAVA_EXE%" %JVM_GC_OPTS% "%MPV_OPT%" -jar "%RUN_JAR%"
    )
) else if defined SHERPA_OPT (
    start "" "%JAVA_EXE%" %JVM_GC_OPTS% "%SHERPA_OPT%" -jar "%RUN_JAR%"
) else (
    start "" "%JAVA_EXE%" %JVM_GC_OPTS% -jar "%RUN_JAR%"
)
endlocal
exit /b 0
