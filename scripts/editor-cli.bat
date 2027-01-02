@echo off
setlocal
if "%JAVA_HOME%"=="" (
    if exist "E:\AI\toolchain\jdk\bin\java.exe" (
        set "JAVA_EXE=E:\AI\toolchain\jdk\bin\java.exe"
    ) else (
        set "JAVA_EXE=java"
    )
) else (
    set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
)

set "SCRIPT_DIR=%~dp0"
set "JAR_PATH=%SCRIPT_DIR%..\app\build\compose\jars\MeloCap-windows-x64-2.0.jar"
if not exist "%JAR_PATH%" (
    echo [ERROR] 未找到打包产物：%JAR_PATH%
    echo 请先执行：set JAVA_HOME=E:\AI\toolchain\jdk ^& gradlew :app:packageUberJarForCurrentOS
    exit /b 1
)

"%JAVA_EXE%" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -Dstdin.encoding=UTF-8 -cp "%JAR_PATH%" com.liverec.desktop.editing.EditorCliMain %*
exit /b %ERRORLEVEL%
