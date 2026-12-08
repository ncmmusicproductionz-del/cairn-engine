# Cairn360 by AtomicHD - https://www.youtube.com/atomichd (Cairn360 License, see LICENSE)
# Cairn first-run setup.
#  1. Finds your Project Zomboid install (or asks you to pick the folder).
#  2. Downloads a Java JDK into .\jdk if there isn't one.
#  3. Compiles the Cairn engine, the Zomboid side and the launcher against YOUR projectzomboid.jar.
#  4. Writes Cairn.bat, which starts the Cairn launcher.
# No game files are copied or downloaded: Cairn reads them from your own install when you play.
# Usage:  powershell -ExecutionPolicy Bypass -File Setup.ps1 [-Game "D:\path\to\ProjectZomboid"]
param([string]$Game)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

function Test-Game($p) { $p -and (Test-Path -LiteralPath "$p\projectzomboid.jar") -and (Test-Path -LiteralPath "$p\media") }

# ---- 1. Project Zomboid
if (-not (Test-Game $Game)) {
    $Game = & "$root\tools\FindGame.ps1" 2>$null
}
if (-not (Test-Game $Game)) {
    Write-Host 'Project Zomboid was not found. Pick the folder that has projectzomboid.jar in it.' -ForegroundColor Yellow
    Add-Type -AssemblyName System.Windows.Forms
    $dlg = New-Object System.Windows.Forms.FolderBrowserDialog
    $dlg.Description = 'Choose your Project Zomboid folder (the one with projectzomboid.jar in it)'
    if ($dlg.ShowDialog() -eq 'OK') { $Game = $dlg.SelectedPath }
}
if (-not (Test-Game $Game)) { Write-Host 'No Project Zomboid folder chosen. You need to own Project Zomboid (Steam) to play Cairn360.' -ForegroundColor Red; exit 1 }
Write-Host "== Project Zomboid: $Game" -ForegroundColor Cyan
Set-Content "$root\gamepath.txt" $Game -Encoding UTF8

# ---- 2. JDK
$jdk = "$root\jdk"
if (-not (Test-Path "$jdk\bin\javac.exe")) {
    Write-Host '== Downloading Temurin JDK 25 (Adoptium)...' -ForegroundColor Cyan
    $zip = "$root\jdk.zip"
    Invoke-WebRequest 'https://api.adoptium.net/v3/binary/latest/25/ga/windows/x64/jdk/hotspot/normal/eclipse' -OutFile $zip -UseBasicParsing
    Expand-Archive $zip "$root\jdk-tmp" -Force
    Move-Item (Get-ChildItem "$root\jdk-tmp" -Directory | Select-Object -First 1).FullName $jdk
    Remove-Item "$root\jdk-tmp", $zip -Recurse -Force
}

# ---- 3. Compile
$out = "$root\out"
Remove-Item "$out\classes", "$out\launcher" -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory "$out\classes", "$out\launcher", "$out\home", "$root\saves" -Force | Out-Null

# the game loop comes from a template
Copy-Item "$root\tools\TestArea.template.java" "$out\TestArea.java" -Force

# LWJGL Vulkan bindings (the game ships LWJGL without them)
New-Item -ItemType Directory "$root\lib" -Force | Out-Null
$vk = "$root\lib\lwjgl-vulkan-3.3.4.jar"
if (-not (Test-Path $vk)) { Invoke-WebRequest 'https://repo1.maven.org/maven2/org/lwjgl/lwjgl-vulkan/3.3.4/lwjgl-vulkan-3.3.4.jar' -OutFile $vk -UseBasicParsing }
# ARF (shader packs) core: its source is not in this repository yet, so it comes from an installed
# Cairn360 mod (cairn.jar), when there is one: your Zomboid Workshop or mods folder, or Steam's workshop folder.
$arf = "$root\lib\cairn-arf.jar"
$look = @("$env:USERPROFILE\Zomboid\Workshop", "$env:USERPROFILE\Zomboid\mods", (Join-Path (Split-Path (Split-Path $Game)) "workshop\content\108600"))
$found = $look | Where-Object { Test-Path $_ } | ForEach-Object { Get-ChildItem $_ -Recurse -Filter cairn.jar -ErrorAction SilentlyContinue } | Select-Object -First 1
if ($found -and -not (Test-Path $arf)) { Copy-Item $found.FullName $arf; Write-Host "== ARF core from $($found.FullName)" -ForegroundColor Cyan }
if (-not (Test-Path $arf)) { Write-Host '== ARF core not found (no installed Cairn360 cairn.jar). Cairn cannot compile until the ARF source is added.' -ForegroundColor Red; exit 1 }
$cp = @("$Game\projectzomboid.jar", $vk, $arf)

# 3D models, rugs and far-tree pictures made from the game's own art can't be in this repository.
# Copy them on this PC only, from an installed Cairn360 mod (the folder cairn.jar came from).
if ($found) {
    $media = Join-Path (Split-Path (Split-Path $found.FullName)) "cairn"
    $dest = "$root\mod\Cairn360\42\media\cairn"
    foreach ($part in "voxel", "rugs", "lod") {
        if (Test-Path "$media\$part") {
            Write-Host "== Copying $part from your Cairn360 mod..." -ForegroundColor Cyan
            robocopy "$media\$part" "$dest\$part" /E /NJH /NJS /NFL /NDL | Out-Null
        }
    }
    foreach ($pack in Get-ChildItem "$media\texturepacks" -Directory -ErrorAction SilentlyContinue) {
        foreach ($part in "tiles", "rugs") {
            if (Test-Path "$($pack.FullName)\$part") {
                robocopy "$($pack.FullName)\$part" "$dest\texturepacks\$($pack.Name)\$part" /E /NJH /NJS /NFL /NDL | Out-Null
            }
        }
    }
} else { Write-Host "== No installed Cairn360 mod: furniture shows as plain boxes (no 3D models)." -ForegroundColor Yellow }
if (Test-Path "$Game\ZombieBuddy.jar") { $cp += "$Game\ZombieBuddy.jar" }
$files = @(Get-ChildItem "$root\src\main\java", "$root\src\zomboid\java", "$root\src\gltest\java" -Recurse -Filter *.java | ForEach-Object FullName) + "$out\TestArea.java"
$files | ForEach-Object { '"' + $_.Replace('\', '/') + '"' } | Set-Content "$out\sources.txt" -Encoding ASCII
Write-Host "== Compiling Cairn ($($files.Count) files)..." -ForegroundColor Cyan
$ErrorActionPreference = 'Continue'
cmd /c "`"$jdk\bin\javac.exe`" -nowarn -encoding UTF-8 --release 17 -cp `"$($cp -join ';')`" -d `"$out\classes`" `"@$out\sources.txt`" > `"$out\compile.log`" 2>&1"
$ok = $LASTEXITCODE
Get-Content "$out\compile.log" | Select-Object -Last 15
$ErrorActionPreference = 'Stop'
$LASTEXITCODE = $ok
if ($LASTEXITCODE -ne 0) { Write-Host "== Cairn did not compile. Full log: $out\compile.log" -ForegroundColor Red; exit 1 }

Write-Host '== Compiling the launcher...' -ForegroundColor Cyan
$lf = Get-ChildItem "$root\launcher\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& "$jdk\bin\javac.exe" -nowarn -encoding UTF-8 --release 17 -d "$out\launcher" @lf
if ($LASTEXITCODE -ne 0) { Write-Host '== The launcher did not compile.' -ForegroundColor Red; exit 1 }
Copy-Item "$root\launcher\icon.png", "$root\launcher\cairn360.ico" "$out\launcher" -Force

# ---- 4. Launcher shortcut and settings
if (-not (Test-Path "$root\launcher.properties")) {
    "game=$($Game.Replace('\', '\\'))" | Set-Content "$root\launcher.properties" -Encoding ASCII
}
@"
@echo off
start "" "%~dp0jdk\bin\javaw.exe" -Dcairn.home="%~dp0." -cp "%~dp0out\launcher" cairn.launcher.Launcher
"@ | Set-Content "$root\Cairn.bat" -Encoding ASCII
Write-Host '== Done. Start Cairn with Cairn.bat' -ForegroundColor Green
