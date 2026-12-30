@echo off
chcp 65001 >nul
title TAR POS Printer
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0printer-agent.ps1"
pause
