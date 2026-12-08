# Cairn360 by AtomicHD - https://www.youtube.com/atomichd (Cairn360 License, see LICENSE)
# Makes a new game on the Cairn engine from the starter template.
# Usage:  powershell -ExecutionPolicy Bypass -File NewGame.ps1 MyGame
# Then:   powershell -ExecutionPolicy Bypass -File games\MyGame\Run.ps1
param([Parameter(Mandatory = $true)][string]$Name)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
if ($Name -notmatch '^[A-Za-z][A-Za-z0-9_]*$') { throw 'Use letters, digits and _ only, starting with a letter (e.g. MyGame).' }
$dest = "$root\games\$Name"
if (Test-Path $dest) { throw "games\$Name already exists." }

Copy-Item "$root\templates\starter" $dest -Recurse
$pkg = $Name.ToLower()
$java = "$dest\src\game\StarterGame.java"
New-Item -ItemType Directory "$dest\src\$pkg" -Force | Out-Null
$text = [IO.File]::ReadAllText($java).Replace('package game;', "package $pkg;").Replace('StarterGame', "${Name}Game").Replace('"My Cairn Game"', "`"$Name`"")
[IO.File]::WriteAllText("$dest\src\$pkg\${Name}Game.java", $text, (New-Object System.Text.UTF8Encoding $false))
Remove-Item "$dest\src\game" -Recurse -Force

@"
# Builds and runs $Name on the Cairn engine.
`$ErrorActionPreference = 'Stop'
`$here = Split-Path -Parent `$MyInvocation.MyCommand.Path
`$root = Split-Path -Parent (Split-Path -Parent `$here)
`$cp = (& "`$root\tools\BuildCore.ps1" | Select-Object -Last 1)
`$out = "`$here\out"
Remove-Item `$out -Recurse -Force -ErrorAction SilentlyContinue
`$src = @(Get-ChildItem "`$here\src" -Recurse -Filter *.java | ForEach-Object FullName)
& "`$root\jdk\bin\javac.exe" -encoding UTF-8 --release 17 -cp `$cp -d `$out `$src
if (`$LASTEXITCODE -ne 0) { throw '$Name did not compile.' }
& "`$root\jdk\bin\java.exe" --enable-native-access=ALL-UNNAMED -cp "`$out;`$cp" $pkg.${Name}Game "`$here\assets"
"@ | Set-Content "$dest\Run.ps1" -Encoding UTF8

Write-Host "== Made games\$Name" -ForegroundColor Green
Write-Host "   Code:   games\$Name\src\$pkg\${Name}Game.java"
Write-Host "   Models: put .glb / .gltf files in games\$Name\assets\models"
Write-Host "   Run:    powershell -ExecutionPolicy Bypass -File games\$Name\Run.ps1"
