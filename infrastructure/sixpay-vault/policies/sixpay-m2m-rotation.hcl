# SIXPAY PROV-4C.6 local-only: application AppRole
# No access to create/update any adoption attestation.
path "secret/data/sixpay/m2m/credentials/*" {
  capabilities = ["read", "create", "update"]
}
path "secret/data/sixpay/m2m/adoptions/*" {
  capabilities = ["read"]
}
