@echo off
setlocal
set "SHELL_EXE=pwsh.exe"
where pwsh.exe >nul 2>nul
if errorlevel 1 set "SHELL_EXE=%USERPROFILE%\.cache\codex-runtimes\codex-primary-runtime\dependencies\native\powershell\pwsh.exe"
if not exist "%SHELL_EXE%" if not "%SHELL_EXE%"=="pwsh.exe" set "SHELL_EXE=powershell.exe"
"%SHELL_EXE%" -NoProfile -File "%~dp0start-local.ps1"
if errorlevel 1 (pause & exit /b 1)
start "" "http://127.0.0.1:15416/login"
