$ErrorActionPreference = 'Stop'
$projectDirectory = Split-Path -Parent $PSScriptRoot
$previousFlag = $env:AURA3D_FETCH_TOKYO_HEIGHTS
$previousJava = $env:JAVA_HOME
Push-Location -LiteralPath $projectDirectory
try {
    $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
    $env:AURA3D_FETCH_TOKYO_HEIGHTS = $projectDirectory
    & .\gradlew.bat :app:testDebugUnitTest --rerun --offline --tests '*.FetchTokyoWikidataHeightsTest'
    if ($LASTEXITCODE -ne 0) { throw 'Tokyo demo heights fetch failed. See the Gradle test report.' }
}
finally {
    $env:AURA3D_FETCH_TOKYO_HEIGHTS = $previousFlag
    $env:JAVA_HOME = $previousJava
    Pop-Location
}
