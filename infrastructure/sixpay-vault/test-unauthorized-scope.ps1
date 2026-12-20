$KeycloakUrl = "http://localhost:8180"
$Realm = "sixpay-m2m-local"
$ClientId = "sixpay-m2m-prov4c7b3-lab-01"

$SecureSecret = Read-Host "Partner client secret" -AsSecureString
$ClientSecret = [System.Net.NetworkCredential]::new(
    "", $SecureSecret
).Password

$Scopes = @(
    "payment.read",
    "payment.initiate",
    "payment.confirmation.read",
    "payment.confirmation.verify",
    "payment.confirmation.resend"
)

try {
    foreach ($Scope in $Scopes) {

        Write-Host "`n[TEST] Scope demande : $Scope"

        try {
            $Response = Invoke-RestMethod `
                -Method Post `
                -Uri "$KeycloakUrl/realms/$Realm/protocol/openid-connect/token" `
                -ContentType "application/x-www-form-urlencoded" `
                -ErrorAction Stop `
                -Body @{
                    grant_type = "client_credentials"
                    client_id = $ClientId
                    client_secret = $ClientSecret
                    scope = $Scope
                }
        }
        catch {
            $ErrorBody = $_.ErrorDetails.Message

            if ($ErrorBody -match '"error"\s*:\s*"invalid_scope"') {
                Write-Host "[PASS] Scope refuse par Keycloak" `
                    -ForegroundColor Green
            }
            else {
                Write-Host "[INCONCLUSIVE] Autre erreur OAuth2 ou HTTP" `
                    -ForegroundColor Yellow
            }

            continue
        }

        try {
            $Payload = $Response.access_token.Split('.')[1]
            $Payload = $Payload.Replace('-', '+').Replace('_', '/')
            $Payload = $Payload.PadRight(
                $Payload.Length + ((4 - $Payload.Length % 4) % 4), '='
            )

            $Claims = [System.Text.Encoding]::UTF8.GetString(
                [Convert]::FromBase64String($Payload)
            ) | ConvertFrom-Json

            $GrantedScopes = @(
                "$($Claims.scope)" -split '\s+' |
                Where-Object { $_ }
            )

            $UnexpectedScopes = @(
                $GrantedScopes | Where-Object { $_ -in $Scopes }
            )

            if ($UnexpectedScopes.Count -eq 0) {
                Write-Host "[PASS] Aucun scope Payment accorde" `
                    -ForegroundColor Green
            }
            else {
                Write-Host "[FAIL] Permission Payment non autorisee obtenue" `
                    -ForegroundColor Red
            }
        }
        finally {
            Remove-Variable Response, Payload, Claims `
                -ErrorAction SilentlyContinue
        }
    }
}
finally {
    Remove-Variable ClientSecret, SecureSecret `
        -ErrorAction SilentlyContinue
}