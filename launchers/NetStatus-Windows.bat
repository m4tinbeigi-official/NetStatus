@echo off
cd /d %~dp0..
where py >nul 2>nul && (py netstatus_gui.py) || (python netstatus_gui.py)
pause
