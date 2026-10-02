# Renders snapshot shots to .snapshots\<shot>@<scale>x.png without ever showing a window.
#
#   .\tools\snap.ps1 list            every registered shot
#   .\tools\snap.ps1 kit 2           a group: every shot named kit-*, at scale 2
#   .\tools\snap.ps1 all             everything
#
# Exit code 0 = all written and none blank; 2 = a shot failed or is blank; 64 = bad arguments.

if ($args.Count -lt 1) {
    Write-Error "usage: .\tools\snap.ps1 <shot|group|all|list> [scale]"
    exit 64
}

$root = Join-Path $PSScriptRoot ".."
$mvn = Join-Path $PSScriptRoot "mvn.ps1"

& $mvn -q -o compile
if ($LASTEXITCODE -ne 0) { & $mvn -q compile; if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE } }

$cp = Join-Path $root "target\cp.txt"
$pom = Join-Path $root "pom.xml"
if (-not (Test-Path $cp) -or (Get-Item $pom).LastWriteTime -gt (Get-Item $cp).LastWriteTime) {
    & $mvn -q -o dependency:build-classpath "-Dmdep.outputFile=target/cp.txt"
    if ($LASTEXITCODE -ne 0) { & $mvn -q dependency:build-classpath "-Dmdep.outputFile=target/cp.txt" }
}

if (-not $env:JAVA_HOME -or -not (Test-Path "$env:JAVA_HOME\bin\java.exe")) {
    $jdk = Get-ChildItem "$env:USERPROFILE\.jdks" -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -match '25' -and (Test-Path "$($_.FullName)\bin\java.exe") } |
        Select-Object -Last 1
    if (-not $jdk) { Write-Error "No JDK 25 found. Set JAVA_HOME."; exit 1 }
    $env:JAVA_HOME = $jdk.FullName
}

Push-Location $root
try {
    $classpath = "target\classes;" + (Get-Content $cp -Raw).Trim()
    & "$env:JAVA_HOME\bin\java.exe" --enable-native-access=ALL-UNNAMED "-Djava.awt.headless=true" "-Dprism.lcdtext=false" `
        -cp $classpath com.terrascope.dev.SnapshotHarness @args
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
