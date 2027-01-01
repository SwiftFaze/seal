<#
.SYNOPSIS
  Builds Seal and installs it for the current user. Run it again to update.
.PARAMETER NoAutostart
  Don't start Seal with Windows.
.PARAMETER Uninstall
  Remove the app and its shortcuts. Your data and audio stay.
#>
param([switch]$NoAutostart, [switch]$Uninstall)
$ErrorActionPreference = 'Stop'

$home_ = Join-Path $env:LOCALAPPDATA 'Seal'
$jar = Join-Path $home_ 'seal.jar'
$startMenu = Join-Path ([Environment]::GetFolderPath('Programs')) 'Seal.lnk'
$startup = Join-Path ([Environment]::GetFolderPath('Startup')) 'Seal.lnk'

function Stop-Seal {
    # Only a process that was started from the installed jar.
    Get-CimInstance Win32_Process -Filter "Name = 'javaw.exe'" |
        Where-Object { $_.CommandLine -and $_.CommandLine.Contains($jar) } |
        ForEach-Object { Stop-Process -Id $_.ProcessId; Wait-Process -Id $_.ProcessId -Timeout 15 -ErrorAction SilentlyContinue }
}

if ($Uninstall) {
    Stop-Seal
    foreach ($file in $startMenu, $startup, $jar) { if (Test-Path $file) { Remove-Item $file } }
    Write-Host "Seal is gone. Its database is still in $home_\data."
    return
}

$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\javaw.exe' } else { (Get-Command javaw).Source }
if (-not (Test-Path $java)) { throw 'Seal needs a JDK, version 21 or newer. Install one and set JAVA_HOME.' }
$major = (Get-Item $java).VersionInfo.ProductMajorPart
if ($major -lt 21) { throw "Seal needs JDK 21 or newer; $java is version $major." }

$repo = Split-Path $PSScriptRoot
Push-Location $repo
try {
    # Clean, or what was deleted from the source since the last build would be installed again.
    & .\mvnw.cmd -B -q clean package -DskipTests
    if ($LASTEXITCODE -ne 0) { throw 'The build failed.' }
} finally { Pop-Location }

Stop-Seal
New-Item -ItemType Directory -Force $home_ | Out-Null
Copy-Item (Join-Path $repo 'target\seal.jar') $jar -Force

function New-SealShortcut($path, $extra) {
    $link = (New-Object -ComObject WScript.Shell).CreateShortcut($path)
    $link.TargetPath = $java
    # Small heap: Seal shares the machine with Live.
    $link.Arguments = "-Xmx192m -XX:+UseSerialGC --enable-native-access=ALL-UNNAMED -jar `"$jar`" " +
        "--seal.data=`"$home_\data`" --logging.file.name=`"$home_\seal.log`" $extra"
    $link.WorkingDirectory = $home_
    $link.Description = 'Seal'
    $link.Save()
}
New-SealShortcut $startMenu '--open'
if ($NoAutostart) { if (Test-Path $startup) { Remove-Item $startup } } else { New-SealShortcut $startup '' }

Start-Process $startMenu
Write-Host 'Seal is running at http://127.0.0.1:4747 and in the notification area.'
