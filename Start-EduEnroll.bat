@echo off
title EduEnroll Course Portal
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-and-run.ps1" %*
if errorlevel 1 (
    echo.
    echo EduEnroll exited with an error. Review the message above.
    pause
)
