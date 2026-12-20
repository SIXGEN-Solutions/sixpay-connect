Get-ChildItem -Path . -Recurse -Filter "TEST-*RevocationEvidence*.xml" |
ForEach-Object {
    $xml = [xml](Get-Content $_.FullName -Raw)

    [PSCustomObject]@{
        Suite    = $xml.testsuite.name
        Tests    = $xml.testsuite.tests
        Failures = $xml.testsuite.failures
        Errors   = $xml.testsuite.errors
        Skipped  = $xml.testsuite.skipped
        Modified = $_.LastWriteTime
    }
} | Format-Table -AutoSize