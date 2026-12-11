@echo off
setlocal
if not exist out mkdir out
if not exist out-test mkdir out-test
dir /s /b src\*.java > sources.txt
javac -cp "lib\h2-2.2.224.jar" -d out @sources.txt
del sources.txt
if errorlevel 1 exit /b 1

dir /s /b test\*.java > test-sources.txt
javac -cp "out;lib\h2-2.2.224.jar" -d out-test @test-sources.txt
del test-sources.txt
if errorlevel 1 exit /b 1

java -cp "out-test;out;lib\h2-2.2.224.jar" com.lifelink.LifeLinkTestSuite
