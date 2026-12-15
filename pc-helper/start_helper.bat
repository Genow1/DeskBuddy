@echo off
title Desk Buddy helper
cd /d "%~dp0"
where python >nul 2>nul || (echo Python is not installed. Get it from https://www.python.org and tick "Add Python to PATH". & pause & exit /b)
python -c "import pynput" 2>nul || (echo Installing pynput... & python -m pip install pynput)
python desk_buddy_helper.py
pause
