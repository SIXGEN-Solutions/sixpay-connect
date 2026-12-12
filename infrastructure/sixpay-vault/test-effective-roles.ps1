$ErrorActionPreference = "Stop"

$KeycloakUrl = "http://127.0.0.1:8180"
$Realm = "sixpay-m2m-local"
$ClientUuid = "4efbb541-6aa5-42f2-8c74-dac56b7e846f"

$AdminApi = "$KeycloakUrl/admin/realms/$Realm"

# Recuperation du service account
$ServiceAccount = Invoke-RestMethod `
    -Method Get `
    -Uri "$AdminApi/clients/$ClientUuid/service-account-user" `
    -Headers $Headers

$UserId = $ServiceAccount.id

Write-Host "[INFO] Service account : $($ServiceAccount.username)"

# Roles directement attribues
$Mappings = Invoke-RestMethod `
    -Method Get `
    -Uri "$AdminApi/users/$UserId/role-mappings" `
    -Headers $Headers

Write-Host "`n[INFO] Roles directement attribues"

$Mappings | ConvertTo-Json -Depth 10

# Roles realm effectifs, composites inclus
$EffectiveRealmRoles = Invoke-RestMethod `
    -Method Get `
    -Uri "$AdminApi/users/$UserId/role-mappings/realm/composite" `
    -Headers $Headers

Write-Host "`n[INFO] Roles realm effectifs"

$EffectiveRealmRoles |
    Select-Object name, composite |
    Format-Table -AutoSize

# Roles effectifs des clients du realm
$Clients = Invoke-RestMethod `
    -Method Get `
    -Uri "$AdminApi/clients" `
    -Headers $Headers

Write-Host "`n[INFO] Roles clients effectifs"

foreach ($Client in $Clients) {

    $Roles = Invoke-RestMethod `
        -Method Get `
        -Uri "$AdminApi/users/$UserId/role-mappings/clients/$($Client.id)/composite" `
        -Headers $Headers

    foreach ($Role in $Roles) {
        [PSCustomObject]@{
            Client = $Client.clientId
            Role   = $Role.name
        }
    }
}

Write-Host "`n[INFO] Inspection terminee. Aucune mutation."