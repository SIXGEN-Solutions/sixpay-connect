$Discovery = curl.exe --fail --silent --show-error --cacert "$PkiRoot\keycloak-lab-ca.crt" https://localhost:8543/realms/master/.well-known/openid-configuration

($Discovery | ConvertFrom-Json).issuer