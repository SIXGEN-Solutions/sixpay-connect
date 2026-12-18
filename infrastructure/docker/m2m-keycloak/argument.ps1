$SpoofedDiscovery = curl.exe --noproxy "*" `
    --ssl-revoke-best-effort `
    --cacert "$CaCert" `
    --fail --silent --show-error `
    -H "X-Forwarded-Host: untrusted.invalid" `
    -H "X-Forwarded-Proto: http" `
    -H "X-Forwarded-Port: 9999" `
    -H "Forwarded: host=untrusted.invalid;proto=http" `
    "$PublicIamUrl/realms/sixpay-m2m/.well-known/openid-configuration"

$SpoofedExitCode = $LASTEXITCODE

Write-Host "KCI06 PROXY HEADER TEST EXIT CODE: $SpoofedExitCode"

if ($SpoofedExitCode -eq 0) {
    $SpoofedDiscovery | ConvertFrom-Json |
        Select-Object issuer, token_endpoint, jwks_uri |
        Format-List
}