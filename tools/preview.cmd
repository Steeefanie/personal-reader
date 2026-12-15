@echo off
setlocal
set "PYTHONUTF8=1"
set "ENTRY=%~dp0preview\preview.py"
set "RUNTIME=%USERPROFILE%\.cache\codex-runtimes\codex-primary-runtime\dependencies\python\python.exe"
if exist "%RUNTIME%" (
    "%RUNTIME%" -B "%ENTRY%" %*
) else (
    where py >nul 2>&1
    if errorlevel 1 (
        python -B "%ENTRY%" %*
    ) else (
        py -3 -B "%ENTRY%" %*
    )
)
if errorlevel 1 pause
