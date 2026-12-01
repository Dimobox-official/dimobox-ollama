@echo off
chcp 65001 >nul
powershell.exe -NoProfile -ExecutionPolicy Bypass -STA -File "%~dp0Dimobox-Ollama-Setup.ps1"
if errorlevel 1 pause
