Get-ChildItem -Path . -Recurse -Filter "TEST-*.xml" |
Where-Object {
    $_.DirectoryName -match 'surefire-reports|failsafe-reports' -and
    $_.Name -match 'M2m'
} |
ForEach-Object {
    [xml]$report = Get-Content -LiteralPath $_.FullName -Raw

    [PSCustomObject]@{
        Suite    = $report.testsuite.name
        Tests    = $report.testsuite.tests
        Failures = $report.testsuite.failures
        Errors   = $report.testsuite.errors
        Skipped  = $report.testsuite.skipped
        Modified = $_.LastWriteTime
    }
} | Format-Table -AutoSize