@echo off
setlocal
cd /d "%~dp0" || exit /b 1
where py >nul 2>nul
if errorlevel 1 goto python
py -3 comparar.py %*
exit /b %errorlevel%
:python
python comparar.py %*
exit /b %errorlevel%
