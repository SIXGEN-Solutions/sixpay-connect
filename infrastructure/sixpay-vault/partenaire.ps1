$Mappers = @(Invoke-RestMethod `
    -Method Get `
    -Uri "$KeycloakUrl/admin/realms/$Realm/clients/$ClientUuid/protocol-mappers/models" `
    -Headers $Headers)

$Mappers | ConvertTo-Json -Depth 10