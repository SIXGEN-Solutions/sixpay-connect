
if ([string]::IsNullOrWhiteSpace($AccessToken)) {
    throw "AccessToken absent de la session PowerShell"
}

function Decode-Base64Url {
    param([string]$Value)

    $Value = $Value.Replace('-', '+').Replace('_', '/')

    while ($Value.Length % 4 -ne 0) {
        $Value += '='
    }

    [System.Text.Encoding]::UTF8.GetString(
        [Convert]::FromBase64String($Value)
    )
}

$Parts = $AccessToken.Split('.')

if ($Parts.Count -ne 3) {
    throw "Le token ne possède pas la structure JWT attendue"
}

$JwtHeader = Decode-Base64Url $Parts[0] | ConvertFrom-Json
$Claims = Decode-Base64Url $Parts[1] | ConvertFrom-Json

$Now = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()

[PSCustomObject]@{
    Algorithm       = $JwtHeader.alg
    KeyId           = $JwtHeader.kid
    Issuer          = $Claims.iss
    Audience        = ($Claims.aud -join ", ")
    AuthorizedParty = $Claims.azp
    ClientId        = $Claims.client_id
    Scope           = $Claims.scope
    RealmRoles      = ($Claims.realm_access.roles -join ", ")
    IssuedAt        = [DateTimeOffset]::FromUnixTimeSeconds([long]$Claims.iat).ToLocalTime()
    ExpiresAt       = [DateTimeOffset]::FromUnixTimeSeconds([long]$Claims.exp).ToLocalTime()
    Expired         = ($Claims.exp -le $Now)
    RemainingSec    = ($Claims.exp - $Now)
} | Format-List
