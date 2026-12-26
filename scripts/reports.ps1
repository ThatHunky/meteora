# What the opt-in reports say (docs/reports-plan.md): the summary, then the crashes with their real names.
#   scripts\reports.ps1 [-Days 30] [-Crashes 10]
param([int]$Days = 30, [int]$Crashes = 10, [string]$Server = 'vps', [string]$Folder = 'opt/meteora-reports')
$root = Split-Path $PSScriptRoot
$run = "cd $Folder && DB=data/reports.db python3 reports.py"
ssh $Server "$run summary $Days"
if ($LASTEXITCODE -ne 0) { exit 1 }
$groups = ssh $Server "$run crashes $Days" | ConvertFrom-Json
$props = Get-Content "$root\local.properties" | Where-Object { $_ -match '^sdk.dir=' }
$sdk = ($props -replace '^sdk.dir=', '') -replace '\\\\', '\' -replace '\\:', ':'
$r8 = Get-ChildItem "$sdk\build-tools\*\lib\d8.jar" -ErrorAction SilentlyContinue | Sort-Object FullName | Select-Object -Last 1
foreach ($g in $groups | Select-Object -First $Crashes) {
    ''
    "$($g.times)x $($g.kind), $($g.app) $($g.build) ($($g.code)), last $($g.last), Android API $($g.android -join ', '), $($g.models -join ', ')"
    $lines = $g.trace | ForEach-Object { if ($_ -like 'at *') { "    $_" } else { $_ } }
    $zip = "$root\mappings\$($g.code).zip"
    if ($g.build -eq 'release' -and $r8 -and (Test-Path $zip)) {
        $dir = Join-Path ([IO.Path]::GetTempPath()) "meteora-mapping-$($g.code)"
        # Every time: a version code can be built again before it is published, with other names.
        Expand-Archive $zip $dir -Force
        $lines | java -cp $r8.FullName com.android.tools.r8.retrace.Retrace "$dir\mapping.txt" 2>$null | Where-Object { $_ -notlike 'Waiting for stack-trace*' }
    }
    else {
        if ($g.build -eq 'release') { "  (names not translated: no $zip)" }
        $lines
    }
}
