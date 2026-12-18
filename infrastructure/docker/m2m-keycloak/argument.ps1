Set-Location "$Repo\infrastructure\docker\m2m-keycloak"

py keycloak_ops.py verify --environment local --config $OpsConfig --dry-run

Write-Host "KCI07 VERIFY DRY-RUN EXIT CODE: $LASTEXITCODE"