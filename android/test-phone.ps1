param([switch]$CheckMicrophone, [string]$AdbPath = "$PSScriptRoot\..\.android-tools\platform-tools\adb.exe")
$ErrorActionPreference = 'Stop'
if (!(Test-Path -LiteralPath $AdbPath)) { $AdbPath = (Get-Command adb.exe).Source }
$serial = & $AdbPath -d get-serialno
if ($LASTEXITCODE -ne 0 -or !$serial -or $serial -eq 'unknown') {
    throw 'Connect one authorized Android test phone over USB.'
}
$model = & $AdbPath -s $serial shell getprop ro.product.model
$mode = 'replay'
if ($CheckMicrophone) {
    $mode = 'microphone'
    Write-Output 'Reading the latest completed microphone test only. This will not start recording.'
} else {
    $apk = Join-Path $PSScriptRoot 'build\InhalerEarLab.apk'
    if (!(Test-Path -LiteralPath $apk)) { $apk = Join-Path $PSScriptRoot "dist\InhalerEarLab.apk" }
    & $AdbPath -s $serial install -r $apk
    if ($LASTEXITCODE -ne 0) { throw 'Installation failed. Check the phone prompt.' }
    & $AdbPath -s $serial shell am force-stop org.breez.ear
    & $AdbPath -s $serial shell run-as org.breez.ear rm -f files/replay.json
    if ($LASTEXITCODE -ne 0) { throw 'Cannot initialize the debug replay.' }
    & $AdbPath -s $serial shell am start -W -n org.breez.ear/.MainActivity --ez replay true
    if ($LASTEXITCODE -ne 0) { throw 'Could not launch the debug app.' }
    Start-Sleep -Seconds 4
}
$raw = & $AdbPath -s $serial shell run-as org.breez.ear cat "files/$mode.json"
if ($LASTEXITCODE -ne 0) { throw 'No completed test. Unlock the phone and run the corresponding test in Inhaler Ear Lab.' }
$result = $raw | ConvertFrom-Json
if ($mode -eq 'replay' -and ($result.source -ne 'synthetic' -or $result.samples -ne 64000)) { throw 'Replay incomplete.' }
if ($CheckMicrophone -and ($result.source -ne 'microphone' -or $result.samples -ne 240000 -or $result.peak -le 0)) {
    throw 'A full 15-second microphone test with a nonzero signal is required.'
}
$previous = -1
foreach ($event in $result.events) {
    if ($event.t_ms -lt $previous -or $event.t_ms -gt $result.samples * 1000 / $result.sample_rate) { throw 'Invalid event order or time.' }
    $previous = $event.t_ms
}
$file = Join-Path $PSScriptRoot "..\ml\reports\phone-$mode.json"
[pscustomobject]@{model=$model;test=$result} | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $file -Encoding UTF8
Write-Output "Completed $mode on $model. This checks the pipeline only."
Get-Content -LiteralPath $file
