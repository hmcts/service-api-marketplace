api_mgmt_rg   = "rg-sps-platform-demo"
api_mgmt_name = "sps-api-mgmt-demo"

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

  # cnp-flux-config apps/amp/amp-marketplace/demo.yaml ingressHost.
  service_url = "https://amp-marketplace.demo.platform.hmcts.net"

  subscription_required = true
}

# ─── Entra validation ─────────────────────────────────────────────────────────────────────────
#
# The stg External ID tenant, which demo shares with AAT.
entra_tenant_id = "db827888-77df-4707-b3d9-24a3dfe32889"

# web-api-marketplace's client ID in that tenant: kvspsextidaat entra-app-web-api-marketplace-client-id,
# the same secret the pod reads as ADMIN_AUTH_AUDIENCE.
entra_audience = "d8cdb4a9-3bcc-42c5-bdf4-f90f66c97cb6"
