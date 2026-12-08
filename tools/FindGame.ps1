# Finds the Project Zomboid folder on this PC and prints it. Checks, in order: CAIRN_GAME_PATH, gamepath.txt,
# Steam's own folder and library list, then the usual places on every drive. A folder counts only if it has
# both projectzomboid.jar and a media folder. Prints nothing and exits 1 if it finds none.
$cands = New-Object System.Collections.Generic.List[string]
if ($env:CAIRN_GAME_PATH) { $cands.Add($env:CAIRN_GAME_PATH.Trim('"')) }
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$saved = Join-Path $here 'gamepath.txt'
if (Test-Path $saved) { $line = (Get-Content $saved -TotalCount 1); if ($line) { $cands.Add($line.Trim().Trim('"')) } }
$steam = $null
try { $steam = (Get-ItemProperty 'HKCU:\Software\Valve\Steam' -ErrorAction Stop).SteamPath } catch { }
if ($steam) {
    $steam = $steam -replace '/', '\'
    $cands.Add("$steam\steamapps\common\ProjectZomboid")
    $vdf = "$steam\steamapps\libraryfolders.vdf"
    if (Test-Path $vdf) {
        foreach ($m in [regex]::Matches((Get-Content $vdf -Raw), '"path"\s+"([^"]+)"')) {
            $cands.Add((($m.Groups[1].Value -replace '\\\\', '\') + '\steamapps\common\ProjectZomboid'))
        }
    }
}
foreach ($d in (Get-PSDrive -PSProvider FileSystem)) {
    foreach ($s in 'SteamLibrary\steamapps\common\ProjectZomboid', 'Steam\steamapps\common\ProjectZomboid',
                   'Program Files (x86)\Steam\steamapps\common\ProjectZomboid', 'Program Files\Steam\steamapps\common\ProjectZomboid',
                   'Games\Steam\steamapps\common\ProjectZomboid', 'Games\SteamLibrary\steamapps\common\ProjectZomboid', 'ProjectZomboid') {
        $cands.Add((Join-Path $d.Root $s))
    }
}
foreach ($c in $cands) {
    if ($c -and (Test-Path -LiteralPath "$c\projectzomboid.jar") -and (Test-Path -LiteralPath "$c\media")) { $c; exit 0 }
}
exit 1
