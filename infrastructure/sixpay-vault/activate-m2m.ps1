$ErrorActionPreference = "Stop"

$SixpayUrl = "http://127.0.0.1:8080"
$ClientId = "sixpay-m2m-prov4c7b3-lab-01"
$PartnerIdentifier = "TRESOR-INS-2026"
$CorrelationId = "prov4c7b3-lab-activation-01"

# 1. Authentification ADMIN SIXPAY
$Username = Read-Host "SIXPAY ADMIN username"
$SecurePassword = Read-Host "SIXPAY ADMIN password" -AsSecureString
$Password = [System.Net.NetworkCredential]::new("", $SecurePassword).Password

try {
    $LoginResponse = Invoke-RestMethod `
        -Method Post `
        -Uri "$SixpayUrl/api/v1/auth/login" `
        -ContentType "application/json" `
        -SessionVariable SixpaySession `
        -Body (@{
            username = $Username
            password = $Password
        } | ConvertTo-Json)
}
finally {
    Remove-Variable Password, SecurePassword -ErrorAction SilentlyContinue
}

if (-not $LoginResponse.authenticated -or
    ($LoginResponse.roles -notcontains "ADMIN" -and
     $LoginResponse.roles -notcontains "ROLE_ADMIN")) {
    throw "Session ADMIN SIXPAY non confirmee"
}

Write-Host "[PASS] Authentification ADMIN SIXPAY" -ForegroundColor Green

# 2. Recuperation du token CSRF
$Me = Invoke-RestMethod `
    -Method Get `
    -Uri "$SixpayUrl/api/v1/auth/me" `
    -WebSession $SixpaySession

$CsrfCookie = $SixpaySession.Cookies.GetCookies(
    [Uri]$SixpayUrl
) | Where-Object { $_.Name -eq "XSRF-TOKEN" } |
    Select-Object -First 1

if (-not $CsrfCookie) {
    throw "Cookie XSRF-TOKEN absent"
}

$SixpayHeaders = @{
    "X-XSRF-TOKEN" = [Uri]::UnescapeDataString($CsrfCookie.Value)
}

Write-Host "[PASS] Token CSRF disponible" -ForegroundColor Green

# 3. Activation du client M2M
$ActivationBody = @{
    clientId = $ClientId
    partnerIdentifier = $PartnerIdentifier
    correlationId = $CorrelationId
} | ConvertTo-Json

Write-Host "[INFO] Activation du client $ClientId"

try {
    $ActivationResponse = Invoke-RestMethod `
        -Method Post `
        -Uri "$SixpayUrl/internal/api/v1/administration/m2m-lifecycle/activations" `
        -WebSession $SixpaySession `
        -Headers $SixpayHeaders `
        -ContentType "application/json" `
        -Body $ActivationBody

    $ActivationResponse | ConvertTo-Json -Depth 10

    if ($ActivationResponse.clientId -eq $ClientId -and
        $ActivationResponse.partnerIdentifier -eq $PartnerIdentifier -and
        $ActivationResponse.keycloakEnabled -eq $true -and
        $ActivationResponse.machineAssociationEnabled -eq $true) {

        Write-Host "[PASS] Activation M2M confirmee" -ForegroundColor Green
    }
    else {
        throw "Etat d'activation non confirme"
    }
}
catch {
    Write-Host "[FAIL] Activation non confirmee" -ForegroundColor Red
    Write-Host "[INFO] Aucun retry automatique"
    throw
}