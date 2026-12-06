$Payload = $PartnerToken.Split('.')[1]
$Payload = $Payload.Replace('-', '+').Replace('_', '/')
$Payload = $Payload.PadRight(
    $Payload.Length + ((4 - $Payload.Length % 4) % 4), '='
)

$Claims = [System.Text.Encoding]::UTF8.GetString(
    [Convert]::FromBase64String($Payload)
) | ConvertFrom-Json

[PSCustomObject]@{
    Issuer          = $Claims.iss
    Audience        = $Claims.aud -join ', '
    AuthorizedParty = $Claims.azp
    ClientId        = $Claims.client_id
    Scope           = $Claims.scope
    RealmRoles      = $Claims.realm_access.roles -join ', '
    ResourceRoles   = $Claims.resource_access | ConvertTo-Json -Depth 5 -Compress
    Expired         = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds() -ge $Claims.exp
} | Format-List