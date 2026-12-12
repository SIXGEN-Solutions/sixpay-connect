# SIXPAY PROV-4C.6 local-only: operator attestation token
# No access to credentials documents.
path "secret/data/sixpay/m2m/adoptions/*" {
  capabilities = ["create", "update", "read"]
}
