
$ErrorActionPreference = "Stop"

$KeycloakUrl = "http://localhost:8180"
$Realm = "sixpay-m2m-local"
$ClientId = "sixpay-m2m-prov4c7b3-lab-02"

$SecureSecret = Read-Host "Disabled partner client secret" -AsSecureString
$ClientSecret = [System.Net.NetworkCredential]::new("", $SecureSecret).Password

Remove-Variable Response, OAuthError, StatusCode `
    -ErrorAction SilentlyContinue

try {
    Write-Host "[TEST] Authentification du client desactive"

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

        $StatusCode = 200
    }
    catch {
        if (-not $_.Exception.Response) {
            throw
        }

        $StatusCode = [int]$_.Exception.Response.StatusCode
        $OAuthError = $_.ErrorDetails.Message | ConvertFrom-Json
    }

    Write-Host "HTTP Status: $StatusCode"

    if ($Response.access_token) {
        throw "[FAIL] JWT emis pour un client desactive"
    }

    Write-Host "OAuth2 error: $($OAuthError.error)"
    Write-Host "Description: $($OAuthError.error_description)"

    if ($StatusCode -in @(400, 401, 403) -and
        $OAuthError.error -in @("unauthorized_client", "invalid_client") -and
        $OAuthError.error_description -match "disabled") {

        Write-Host "[PASS] Authentification refusee : client desactive" `
            -ForegroundColor Green
    }
    else {
        Write-Host "[REVIEW] Cause du refus a verifier" `
            -ForegroundColor Yellow
    }
}
finally {
    Remove-Variable ClientSecret, SecureSecret, Response `
        -ErrorAction SilentlyContinue
}
