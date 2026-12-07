param(
    [int]$Port = 8080,
    [switch]$NoBrowser
)

$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

$url = "http://localhost:$Port"

# Check if already running on target port
try {
    $health = Invoke-RestMethod -Uri "$url/api/health" -TimeoutSec 2 -ErrorAction Stop
    if ($health.success -and $health.data.service -eq "EduEnroll") {
        Write-Host "EduEnroll is already running at $url" -ForegroundColor Green
        if (-not $NoBrowser) {
            Start-Process $url
        }
        exit 0
    }
} catch {
    # Not running yet; continue normal startup
}

# 1. Compile Native C Engine (or reuse existing binary if gcc is unavailable)
Write-Host "[1/3] Checking Native C Engine (c/enrollment_engine.c)..." -ForegroundColor Cyan
$gccCmd = Get-Command gcc -ErrorAction SilentlyContinue
if ($gccCmd) {
    & $gccCmd.Source -O2 -Wall -Wextra -o "c\enrollment_engine.exe" "c\enrollment_engine.c"
    Write-Host "      -> Built c\enrollment_engine.exe" -ForegroundColor Green
} elseif (Test-Path "c\enrollment_engine.exe") {
    Write-Host "      -> gcc not found; using existing c\enrollment_engine.exe" -ForegroundColor Yellow
} else {
    throw "Neither gcc nor prebuilt c\enrollment_engine.exe was found."
}

# 2. Locate JDK (PATH or local .jdks)
$javacCmd = Get-Command javac -ErrorAction SilentlyContinue
$javaCmd  = Get-Command java -ErrorAction SilentlyContinue

if (-not $javacCmd -or -not $javaCmd) {
    $jdkBin = Get-ChildItem "$env:USERPROFILE\.jdks\*\bin\javac.exe" -ErrorAction SilentlyContinue |
        Select-Object -First 1 -ExpandProperty DirectoryName
    if ($jdkBin) {
        $javacPath = Join-Path $jdkBin "javac.exe"
        $javaPath  = Join-Path $jdkBin "java.exe"
    } else {
        throw "Java JDK not found! Please install JDK 17+ or add javac/java to PATH."
    }
} else {
    $javacPath = $javacCmd.Source
    $javaPath  = $javaCmd.Source
}

Write-Host "[2/3] Compiling Java Backend..." -ForegroundColor Cyan
New-Item -ItemType Directory -Force -Path "java\out" | Out-Null
$javaFiles = Get-ChildItem -Recurse -Filter "*.java" "java\src" | ForEach-Object { $_.FullName }
& $javacPath -Xlint:all -encoding UTF-8 -d "java\out" $javaFiles
Write-Host "      -> Compiled $($javaFiles.Count) Java source files" -ForegroundColor Green

# 3. Open browser once server responds, then run Java Web Server
if (-not $NoBrowser) {
    Start-Job -ScriptBlock {
        param($TargetUrl)
        for ($i = 0; $i -lt 25; $i++) {
            Start-Sleep -Milliseconds 200
            try {
                $res = Invoke-RestMethod -Uri "$TargetUrl/api/health" -TimeoutSec 1 -ErrorAction Stop
                if ($res.success) {
                    Start-Process $TargetUrl
                    break
                }
            } catch {}
        }
    } -ArgumentList $url | Out-Null
}

Write-Host "[3/3] Starting EduEnroll Portal at $url (Press Ctrl+C to stop)..." -ForegroundColor Cyan
& $javaPath -cp "java\out" com.enroll.Main $Port
