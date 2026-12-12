$SixpayUrl = "http://localhost:8080"
$PaymentReference = "PAY-00000000000000000000000000"

if (-not $PartnerToken) {
    throw "Token partenaire absent"
}

try {
    $Response = Invoke-WebRequest `
        -Method Get `
        -Uri "$SixpayUrl/api/v1/payments/$PaymentReference" `
        -Headers @{
            Authorization = "Bearer $PartnerToken"
        } `
        -UseBasicParsing `
        -ErrorAction Stop

    $StatusCode = [int]$Response.StatusCode
}
catch {
    if (-not $_.Exception.Response) {
        throw
    }

    $StatusCode = [int]$_.Exception.Response.StatusCode
}

Write-Host "HTTP Status: $StatusCode"

switch ($StatusCode) {
    403 {
        Write-Host "[PASS] JWT valide, permission Payment absente" `
            -ForegroundColor Green
    }
    401 {
        Write-Host "[FAIL] JWT non authentifie ou expire" `
            -ForegroundColor Red
    }
    default {
        Write-Host "[FAIL] Statut HTTP inattendu" `
            -ForegroundColor Red
    }
}