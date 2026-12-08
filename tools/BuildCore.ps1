# Cairn360 by AtomicHD - https://www.youtube.com/atomichd (Cairn360 License, see LICENSE)
# Builds the Cairn core engine (no Project Zomboid needed).
# Downloads a JDK into .\jdk and LWJGL + JOML into .\lib\core when they're missing,
# then compiles src\main\java into out\core. Prints the classpath a game needs.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)

$jdk = "$root\jdk"
if (-not (Test-Path "$jdk\bin\javac.exe")) {
    Write-Host '== Downloading Temurin JDK 25 (Adoptium)...' -ForegroundColor Cyan
    $zip = "$root\jdk.zip"
    Invoke-WebRequest 'https://api.adoptium.net/v3/binary/latest/25/ga/windows/x64/jdk/hotspot/normal/eclipse' -OutFile $zip -UseBasicParsing
    Expand-Archive $zip "$root\jdk-tmp" -Force
    Move-Item (Get-ChildItem "$root\jdk-tmp" -Directory | Select-Object -First 1).FullName $jdk
    Remove-Item "$root\jdk-tmp", $zip -Recurse -Force
}

$lib = "$root\lib\core"
New-Item -ItemType Directory $lib -Force | Out-Null
$maven = 'https://repo1.maven.org/maven2'
$v = '3.3.4'
$jars = @("org/joml/joml/1.10.8/joml-1.10.8.jar")
foreach ($a in 'lwjgl', 'lwjgl-glfw', 'lwjgl-opengl') {
    $jars += "org/lwjgl/$a/$v/$a-$v.jar"
    $jars += "org/lwjgl/$a/$v/$a-$v-natives-windows.jar"
}
$jars += "org/lwjgl/lwjgl-vulkan/$v/lwjgl-vulkan-$v.jar"
foreach ($j in $jars) {
    $f = Join-Path $lib (Split-Path $j -Leaf)
    if (-not (Test-Path $f)) { Write-Host "== Downloading $(Split-Path $j -Leaf)" -ForegroundColor Cyan; Invoke-WebRequest "$maven/$j" -OutFile $f -UseBasicParsing }
}
$cp = (Get-ChildItem "$lib\*.jar" | ForEach-Object FullName) -join ';'

$out = "$root\out\core"
$newest = (Get-ChildItem "$root\src\main\java" -Recurse -Filter *.java | Sort-Object LastWriteTime -Descending | Select-Object -First 1).LastWriteTime
$stamp = "$out\.built"
if (-not (Test-Path $stamp) -or (Get-Item $stamp).LastWriteTime -lt $newest) {
    Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
    New-Item -ItemType Directory $out -Force | Out-Null
    Get-ChildItem "$root\src\main\java" -Recurse -Filter *.java | ForEach-Object { '"' + $_.FullName.Replace('\', '/') + '"' } | Set-Content "$root\out\core-src.txt" -Encoding ASCII
    Write-Host '== Compiling the Cairn core...' -ForegroundColor Cyan
    $ErrorActionPreference = 'Continue'
    cmd /c "`"$jdk\bin\javac.exe`" -nowarn -encoding UTF-8 --release 17 -cp `"$cp`" -d `"$out`" `"@$root\out\core-src.txt`" > `"$root\out\core.log`" 2>&1"
    if ($LASTEXITCODE -ne 0) { Get-Content "$root\out\core.log" | Select-Object -Last 20; throw 'The Cairn core did not compile.' }
    $ErrorActionPreference = 'Stop'
    Copy-Item "$root\src\main\resources\*" $out -Recurse -Force
    Set-Content $stamp (Get-Date) -Encoding ASCII
}
"$out;$cp"
