# PowerShell runner for the Query Rewrite Anonymization Engine Demo

$ErrorActionPreference = "Stop"

Write-Host "======================================================================" -ForegroundColor Cyan
Write-Host " Query Rewrite Anonymization Engine Showcase Demo" -ForegroundColor Cyan
Write-Host "======================================================================" -ForegroundColor Cyan

if (-not $env:JAVA_HOME) {
    if (Test-Path "C:\Program Files\Java\jdk-21.0.10") {
        $env:JAVA_HOME = "C:\Program Files\Java\jdk-21.0.10"
    }
}

$mvnCmd = "mvn"
if (Test-Path "C:\Program Files\Apache\apache-maven-3.10.2\bin\mvn.cmd") {
    $mvnCmd = "C:\Program Files\Apache\apache-maven-3.10.2\bin\mvn.cmd"
}

Write-Host "Using JAVA_HOME: $env:JAVA_HOME" -ForegroundColor DarkGray
Write-Host "Using Maven:     $mvnCmd" -ForegroundColor DarkGray
Write-Host ""

& $mvnCmd compile exec:java
