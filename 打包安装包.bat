@echo off
setlocal
chcp 65001 >nul
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0packaging\build-installer.ps1"
set "ExitCode=%ERRORLEVEL%"
if not "%ExitCode%"=="0" (
    echo.
    echo 安装包打包失败，错误码：%ExitCode%
    pause
    exit /b %ExitCode%
)
echo.
echo 安装包已生成："%~dp0dist\MeloCap-Setup-1.0.0-x64.exe"
pause
endlocal
exit /b 0
