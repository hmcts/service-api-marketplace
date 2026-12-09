api_mgmt_rg   = "rg-sps-platform-sbox"
api_mgmt_name = "sps-api-mgmt-sbox"

apim_product = {
  name = "amp-marketplace"

  subscription_required         = true
  subscriptions_limit           = 20
  approval_required             = false
  published                     = true
  product_access_control_groups = ["developers", "administrators", "guests"]
}

api = {
  openapi_spec_path = "../infrastructure/amp/specs/api-marketplace.openapi.yml"

  # cnp-flux-config apps/amp/amp-marketplace/sbox.yaml ingressHost.
  service_url = "https://amp-marketplace.sandbox.platform.hmcts.net"

  subscription_required = true
}

# ─── Entra validation ─────────────────────────────────────────────────────────────────────────
#
# The sbox External ID tenant, as amp-try-it-now's apim/sbox.tfvars.
entra_tenant_id = "d44f885c-4fac-47bf-afde-d7d861ec4d7b"

# web-api-marketplace's client ID in that tenant: kvspsextidsbox entra-app-web-api-marketplace-client-id,
# the same secret the pod reads as ADMIN_AUTH_AUDIENCE.
entra_audience = "8d56b09c-7e56-4bbb-8aa7-b26e1fc67969"
