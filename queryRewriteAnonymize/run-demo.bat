@echo off
setlocal
echo ======================================================================
echo  Query Rewrite Anonymization Engine Showcase Demo
echo ======================================================================

REM Check for JAVA_HOME or set default installed location
if "%JAVA_HOME%"=="" (
    if exist "C:\Program Files\Java\jdk-21.0.10" (
        set "JAVA_HOME=C:\Program Files\Java\jdk-21.0.10"
    )
)

REM Find Maven
set "MVN_CMD=mvn"
if exist "C:\Program Files\Apache\apache-maven-3.10.2\bin\mvn.cmd" (
    set "MVN_CMD=C:\Program Files\Apache\apache-maven-3.10.2\bin\mvn.cmd"
)

echo Using JAVA_HOME: %JAVA_HOME%
echo Using Maven: %MVN_CMD%
echo.

call "%MVN_CMD%" compile exec:java

if %ERRORLEVEL% neq 0 (
    echo.
    echo [ERROR] Demo execution failed with exit code %ERRORLEVEL%
    exit /b %ERRORLEVEL%
)

endlocal
