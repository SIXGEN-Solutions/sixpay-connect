$H2Compose = @(
    "-p", "sixpay-keycloak-h2",
    "--env-file", ".env.kci-h2",
    "-f", "docker-compose.common.yml",
    "-f", "docker-compose.h2.yml",
    "-f", "docker-compose.local.yml"
)
$PgCompose = @(
    "-p", "sixpay-keycloak-pg-local",
    "--env-file", ".env.kci-pg-local",
    "-f", "docker-compose.common.yml",
    "-f", "docker-compose.postgres.yml",
    "-f", "docker-compose.local.yml"
)