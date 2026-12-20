$ErrorActionPreference = "Stop"

$KeycloakUrl = "http://localhost:8180"
$Realm = "sixpay-m2m-local"
$ClientId = "sixpay-m2m-prov4c7b3-lab-01"

Remove-Variable PartnerToken, PartnerHeaders, TokenResponse `
    -ErrorAction SilentlyContinue

$SecureSecret = Read-Host "Partner client secret" -AsSecureString
$ClientSecret = [System.Net.NetworkCredential]::new(
    "", $SecureSecret
).Password

try {
    $TokenResponse = Invoke-RestMethod `
        -Method Post `
        -Uri "$KeycloakUrl/realms/$Realm/protocol/openid-connect/token" `
        -ContentType "application/x-www-form-urlencoded" `
        -Body @{
            grant_type = "client_credentials"
            client_id = $ClientId
            client_secret = $ClientSecret
        }

    if (-not $TokenResponse.access_token) {
        throw "Aucun access token retourne"
    }

    $PartnerToken = $TokenResponse.access_token

    $PartnerHeaders = @{
        Authorization = "Bearer $PartnerToken"
    }

    Write-Host "[PASS] Authentification M2M partenaire" `
        -ForegroundColor Green

    Write-Host "[INFO] Client : $ClientId"
    Write-Host "[INFO] Expiration : $($TokenResponse.expires_in) secondes"
}
catch {
    Remove-Variable PartnerToken, PartnerHeaders `
        -ErrorAction SilentlyContinue

    Write-Host "[FAIL] Authentification M2M partenaire" `
        -ForegroundColor Red

    throw
}
finally {
    Remove-Variable ClientSecret, SecureSecret, TokenResponse `
        -ErrorAction SilentlyContinue
}