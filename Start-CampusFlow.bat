@echo off
cd /d "%~dp0"
where java >nul 2>&1
if errorlevel 1 (
  echo Install JDK 21 and make sure Java is available on PATH.
  pause
  exit /b 1
)
echo Open http://localhost:8080 after the server starts.
java CampusFlow.java %*
if errorlevel 1 pause
