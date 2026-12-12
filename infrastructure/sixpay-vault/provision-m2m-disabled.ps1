
$ErrorActionPreference = "Stop"

$SixpayUrl = "http://127.0.0.1:8080"
$ClientId = "sixpay-m2m-prov4c7b3-lab-02"
$PartnerIdentifier = "TRESOR-INS-2026"
$CorrelationId = "prov4c7b3-lab-provision-02"

# Authentification ADMIN SIXPAY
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

# Recuperation CSRF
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

# Provisionnement du client desactive
$ProvisionBody = @{
    clientId = $ClientId
    partnerIdentifier = $PartnerIdentifier
    correlationId = $CorrelationId
} | ConvertTo-Json

Write-Host "[INFO] Provisionnement du client $ClientId"

try {
    $ProvisionResponse = Invoke-RestMethod `
        -Method Post `
        -Uri "$SixpayUrl/internal/api/v1/administration/m2m-provisioning" `
        -WebSession $SixpaySession `
        -Headers $SixpayHeaders `
        -ContentType "application/json" `
        -Body $ProvisionBody

    $ProvisionResponse | ConvertTo-Json -Depth 10

    if ($ProvisionResponse.clientId -ceq $ClientId -and
        $ProvisionResponse.partnerIdentifier -ceq $PartnerIdentifier -and
        $ProvisionResponse.keycloakEnabled -is [bool] -and
        $ProvisionResponse.keycloakEnabled -eq $false -and
        $ProvisionResponse.machineAssociationEnabled -is [bool] -and
        $ProvisionResponse.machineAssociationEnabled -eq $false) {

        Write-Host "[PASS] Provisionnement desactive confirme" `
            -ForegroundColor Green
    }
    else {
        throw "Etat de provisionnement non conforme"
    }
}
catch {
    Write-Host "[FAIL] Provisionnement non confirme" -ForegroundColor Red
    Write-Host "[INFO] Aucun retry automatique"
    throw
}
