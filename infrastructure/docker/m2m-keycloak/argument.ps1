$GKeycloakAfter = docker compose @GCompose ps -q keycloak

Write-Host "Keycloak container recreated: $($GKeycloakBefore -ne $GKeycloakAfter)"