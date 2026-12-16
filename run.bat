@echo off
setlocal
cd /d "%~dp0"
if not exist build mkdir build
javac --release 11 -Xlint:all -d build src\*.java test\*.java
if errorlevel 1 exit /b 1
if "%~1"=="--test" goto tests
java -cp build Main %*
exit /b %errorlevel%
:tests
java -cp build MicrokernelTests
if errorlevel 1 exit /b 1
java -cp build Part3Tests
if errorlevel 1 exit /b 1
java -cp build Part4Tests
if errorlevel 1 exit /b 1
java -cp build Part5Tests
if errorlevel 1 exit /b 1
java -Dmk.policy=LRU -cp build Part5Tests
exit /b %errorlevel%
