@echo off
chcp 65001 >nul
set "CURRENT_DIR=%cd%"
title Claude Code [CommandCodeGo] - %CURRENT_DIR%

powershell -NoProfile -ExecutionPolicy Bypass -Command ". 'E:\API\core\Launcher.ps1'; Invoke-Launcher -ChannelId 'commandcode' -Args '%*'"
