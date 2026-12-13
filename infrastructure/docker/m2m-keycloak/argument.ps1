$ProdContainerAfter = docker compose @ProdCompose ps -q keycloak

Write-Host "PROD container recreated: $([bool]($ProdContainerBefore -and $ProdContainerAfter -and ($ProdContainerBefore -ne $ProdContainerAfter)))"