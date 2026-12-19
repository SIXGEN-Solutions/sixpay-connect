$ErrorActionPreference = "Stop"

$KeycloakUrl = "http://localhost:8180"
$SixpayUrl = "http://localhost:8080"
$Realm = "sixpay-m2m-local"
$ClientId = "sixpay-m2m-prov4c6-lab-01"
$PaymentReference = "PAY-00000000000000000000000000"

$SecureSecret = Read-Host "Secret ACTUEL du client historique PROV-4C.6" -AsSecureString
$ClientSecret = [System.Net.NetworkCredential]::new(
    "", $SecureSecret
).Password

try {
    $Response = Invoke-RestMethod `
        -Method Post `
        -Uri "$KeycloakUrl/realms/$Realm/protocol/openid-connect/token" `
        -ContentType "application/x-www-form-urlencoded" `
        -Body @{
            grant_type = "client_credentials"
            client_id = $ClientId
            client_secret = $ClientSecret
        }

    $NegativeToken = $Response.access_token

    Write-Host "[PASS] JWT historique obtenu" -ForegroundColor Green

    # Inspection des claims
    $Payload = $NegativeToken.Split('.')[1]
    $Payload = $Payload.Replace('-', '+').Replace('_', '/')
    $Payload = $Payload.PadRight(
        $Payload.Length + ((4 - $Payload.Length % 4) % 4), '='
    )

    $Claims = [System.Text.Encoding]::UTF8.GetString(
        [Convert]::FromBase64String($Payload)
    ) | ConvertFrom-Json

    if ($Claims.azp -ne $ClientId -or
        $Claims.iss -ne "$KeycloakUrl/realms/$Realm" -or
        [DateTimeOffset]::UtcNow.ToUnixTimeSeconds() -ge $Claims.exp) {
        throw "JWT negatif non conforme aux preconditions"
    }

    if (@($Claims.aud) -contains "sixpay-api") {
        throw "Ce JWT contient sixpay-api : test negatif impossible"
    }

    Write-Host "[PASS] Audience SIXPAY absente" -ForegroundColor Green

    # Appel Payment
    try {
        $PaymentResponse = Invoke-WebRequest `
            -Method Get `
            -Uri "$SixpayUrl/api/v1/payments/$PaymentReference" `
            -Headers @{
                Authorization = "Bearer $NegativeToken"
            } `
            -UseBasicParsing

        $StatusCode = [int]$PaymentResponse.StatusCode
    }
    catch {
        if (-not $_.Exception.Response) {
            throw
        }

        $StatusCode = [int]$_.Exception.Response.StatusCode
    }

    Write-Host "HTTP Status: $StatusCode"

    if ($StatusCode -eq 401) {
        Write-Host "[PASS] JWT sans audience SIXPAY refuse" `
            -ForegroundColor Green
    }
    else {
        throw "Statut HTTP inattendu : $StatusCode"
    }
}
finally {
    Remove-Variable ClientSecret, SecureSecret, Response, `
        NegativeToken, Payload, Claims -ErrorAction SilentlyContinue
}