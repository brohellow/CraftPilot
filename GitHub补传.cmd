@echo off
cd /d "%~dp0"
python -X utf8 tools/github_sync.py
pause
