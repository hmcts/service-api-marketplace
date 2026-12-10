api_mgmt_rg   = "rg-sps-platform-ithc"
api_mgmt_name = "sps-api-mgmt-ithc"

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

  # cnp-flux-config apps/amp/amp-marketplace/ithc.yaml ingressHost.
  service_url = "https://amp-marketplace.ithc.platform.hmcts.net"

  subscription_required = true
}

# ─── Entra validation ─────────────────────────────────────────────────────────────────────────
#
# The stg External ID tenant, which ITHC shares with aat and demo.
entra_tenant_id = "db827888-77df-4707-b3d9-24a3dfe32889"

# web-api-marketplace's client ID in that tenant: kvspsextidaat entra-app-web-api-marketplace-client-id.
# ITHC's web app and pod read a copy of that secret (the pod as ADMIN_AUTH_AUDIENCE), so it is the
# same value as aat and demo.
entra_audience = "d8cdb4a9-3bcc-42c5-bdf4-f90f66c97cb6"
