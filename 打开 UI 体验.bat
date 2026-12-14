@echo off
setlocal
cd /d "%~dp0"
set "JAVA_HOME=E:\AI\toolchain\jdk"
set "JAR=app\build\compose\jars\MeloCap-windows-x64-1.0.0.jar"

if not exist "%JAVA_HOME%\bin\javaw.exe" (
    echo JDK not found at "%JAVA_HOME%"
    pause
    exit /b 1
)
if not exist "%JAR%" (
    call gradlew.bat :app:packageUberJarForCurrentOS --console=plain
    if errorlevel 1 exit /b 1
)
if /i "%~1"=="--demo" goto demo
start "MeloCap" "%JAVA_HOME%\bin\javaw.exe" -Dfile.encoding=UTF-8 -jar "%JAR%" --compare-ui
exit /b %errorlevel%

:demo
set "SHOWCASE_HOME=%~dp0build\ui-showcase-home"
set "SHOWCASE_ASSETS=%~dp0build\ui-showcase-assets"
for %%V in (ridge-broll.mp4 ridge-original.mp4) do (
    if not exist "%SHOWCASE_ASSETS%\%%V" (
        echo Demo asset not found at "%SHOWCASE_ASSETS%\%%V"
        pause
        exit /b 1
    )
)

start "MeloCap UI Showcase" "%JAVA_HOME%\bin\javaw.exe" -Dfile.encoding=UTF-8 "-Duser.home=%SHOWCASE_HOME%" -Dliverec.showcase=true "-Dliverec.showcase.assets=%SHOWCASE_ASSETS%" -jar "%JAR%"
endlocal
