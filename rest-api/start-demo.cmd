@echo off
setlocal
set "JAVA_EXE=java.exe"
if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
set "DEMO_JAR=%~dp0smart-integration-rest-api-1.0.0-beta.4.jar"
if not exist "%DEMO_JAR%" (
  echo Download the release JAR and place it next to start-demo.cmd.
  pause
  exit /b 1
)
"%JAVA_EXE%" -Djava.awt.headless=false -jar "%DEMO_JAR%" --spring.profiles.active=demo --server.address=127.0.0.1 --server.port=0 --demo.open-browser=true
if errorlevel 1 (
  echo Demo startup failed. Check the message above and use Java 21.
  pause
  exit /b 1
)
