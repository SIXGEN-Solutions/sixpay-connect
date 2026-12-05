$ErrorActionPreference = "Stop"

try {
    Invoke-RestMethod `
        -Uri "http://127.0.0.1:8080/internal/api/v1/administration/m2m-lifecycle/rotations" `
        -Method Post `
        -WebSession $session `
        -Headers $headers `
        -ContentType "application/json" `
        -Body '{}' `
        -ErrorAction Stop

    Write-Host "[FAIL] Requete acceptee"
}
catch {
    $response = $_.Exception.Response

    if (-not $response) {
        throw
    }

    $status = [int]$response.StatusCode

    switch ($status) {
        404 { Write-Host "[PASS] Endpoint HTTP absent" -ForegroundColor Green }
        401 { Write-Host "[FAIL] Session non authentifiee" -ForegroundColor Red }
        403 { Write-Host "[CHECK] Acces refuse : verifier session et CSRF" -ForegroundColor Yellow }
        default { Write-Host "[CHECK] HTTP $status : endpoint non valide" }
    }
}