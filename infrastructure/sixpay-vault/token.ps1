$KeycloakUrl = "http://127.0.0.1:8180"
$Realm = "sixpay-m2m-local"
$AdminClientId = "sixpay-m2m-admin"
$ClientId = "sixpay-m2m-prov4c7b3-lab-01"

Remove-Variable Headers, TokenResponse -ErrorAction SilentlyContinue

$SecureSecret = Read-Host "Keycloak admin client secret" -AsSecureString
$AdminSecret = [System.Net.NetworkCredential]::new("", $SecureSecret).Password

try {
    $TokenResponse = Invoke-RestMethod `
        -Method Post `
        -Uri "$KeycloakUrl/realms/$Realm/protocol/openid-connect/token" `
        -ContentType "application/x-www-form-urlencoded" `
        -ErrorAction Stop `
        -Body @{
            grant_type = "client_credentials"
            client_id = $AdminClientId
            client_secret = $AdminSecret
        }

    if (-not $TokenResponse.access_token) {
        throw "Aucun access token retourne par Keycloak"
    }

    $Headers = @{
        Authorization = "Bearer $($TokenResponse.access_token)"
    }

    Write-Host "[PASS] Authentification Keycloak ADMIN" -ForegroundColor Green
    Write-Host "[INFO] Client : $AdminClientId"
    Write-Host "[INFO] Expiration : $($TokenResponse.expires_in) secondes"
}
catch {
    Remove-Variable Headers -ErrorAction SilentlyContinue
    Write-Host "[FAIL] Authentification Keycloak ADMIN" -ForegroundColor Red
    throw
}
finally {
    Remove-Variable AdminSecret, SecureSecret, TokenResponse `
        -ErrorAction SilentlyContinue
}