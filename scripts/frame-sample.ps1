# Capture one repeatable interaction per run. Keep cold and warm runs separate.
# Example: ./scripts/frame-sample.ps1 -Device emulator-5554 -Scenario library -Cache warm
[CmdletBinding(DefaultParameterSetName='Live')]
param(
    [Parameter(Mandatory,ParameterSetName='Live')][string]$Device,
    [Parameter(Mandatory,ParameterSetName='Replay')][string]$Capture,
    [Parameter(Mandatory)][string]$Scenario,
    [Parameter(Mandatory)][ValidateSet('cold','warm')][string]$Cache,
    [string]$Adb='adb',
    [ValidateRange(1,120)][int]$Seconds=10,
    [ValidateRange(24,240)][int]$Hz=60
)
$ErrorActionPreference='Stop'
function Get-FrameDistribution([double[]]$Milliseconds) {
    if (!$Milliseconds.Count) { return $null }
    $ordered = @($Milliseconds | Sort-Object)
    $result = [ordered]@{samples=$ordered.Count}
    foreach ($p in 50,95,99) {
        $result["p$p"] = [Math]::Round($ordered[[Math]::Ceiling($ordered.Count*$p/100)-1],2)
    }
    return $result
}
if ($Capture) {
    $lines = Get-Content -LiteralPath $Capture
} else {
    $package='com.cinerealm.app'
    $previous = (& $Adb -s $Device shell getprop log.tag.CineFrames | Out-String).Trim()
    if ($LASTEXITCODE) { throw 'Device unavailable' }
    try {
        & $Adb -s $Device shell setprop log.tag.CineFrames DEBUG
        $since = (& $Adb -s $Device shell date +%s | Out-String).Trim()
        & $Adb -s $Device shell dumpsys gfxinfo $package reset | Out-Null
        Write-Host "Perform $Scenario now ($Seconds seconds)"
        Start-Sleep -Seconds $Seconds
        $lines = @(& $Adb -s $Device shell dumpsys gfxinfo $package framestats)
        $lines += @(& $Adb -s $Device logcat -d -T "$since.000" -s CineFrames:D)
    } finally {
        if ($previous) { & $Adb -s $Device shell setprop log.tag.CineFrames $previous }
        else { & $Adb -s $Device shell "setprop log.tag.CineFrames ''" }
    }
}
$frames = @()
$inputs = @()
$first = @()
$fields = @()
foreach ($line in $lines) {
    if ($line -match 'firstFrameMs=(\d+)') { $first += [double]$Matches[1] }
    if ($line -match '^Flags,') { $fields = $line.Trim().Split(','); continue }
    if (!$fields.Count -or $line -notmatch '^0,') { continue }
    $values = $line.Split(',')
    $end = [long]$values[$fields.IndexOf('FrameCompleted')]
    $start = [long]$values[$fields.IndexOf('IntendedVsync')]
    if ($end -le $start -or $end -eq [long]::MaxValue) { continue }
    $frames += ($end-$start)/1e6
    if ($fields.Contains('NewestInputEvent')) {
        $eventTime = [long]$values[$fields.IndexOf('NewestInputEvent')]
        if ($eventTime -gt 0 -and $eventTime -lt $end) { $inputs += ($end-$eventTime)/1e6 }
    }
}
if (!$frames.Count) { throw 'No completed frames. Check that framestats is available and the app was active.' }
[PSCustomObject]@{
    scenario=$Scenario
    cache=$Cache
    hz=$Hz
    frameMs=Get-FrameDistribution $frames
    overBudget=@($frames | Where-Object { $_ -gt 1000/$Hz }).Count
    inputToFrameCompletionMs=Get-FrameDistribution $inputs
    playerFirstFrameMs=Get-FrameDistribution $first
} | ConvertTo-Json
