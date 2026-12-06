$KeycloakUrl = "http://localhost:8180"
$Realm = "sixpay-m2m-local"
$ClientId = "sixpay-m2m-prov4c6-lab-01"

$TokenUrl = "$KeycloakUrl/realms/$Realm/protocol/openid-connect/token"

$SecureSecret = Read-Host "Client secret courant" -AsSecureString
$ClientSecret = [System.Net.NetworkCredential]::new("", $SecureSecret).Password

try {
    $TokenResponse = Invoke-RestMethod `
        -Uri $TokenUrl `
        -Method Post `
        -ContentType "application/x-www-form-urlencoded" `
        -Body @{
            grant_type    = "client_credentials"
            client_id     = $ClientId
            client_secret = $ClientSecret
        }

    $AccessToken = $TokenResponse.access_token

    [PSCustomObject]@{
        TokenObtained = -not [string]::IsNullOrWhiteSpace($AccessToken)
        TokenType     = $TokenResponse.token_type
        ExpiresIn     = $TokenResponse.expires_in
        Scope         = $TokenResponse.scope
    }
}
finally {
    Remove-Variable ClientSecret, SecureSecret -ErrorAction SilentlyContinue
}