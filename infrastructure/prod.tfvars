# The subscription holding cft-prod-vnet, which the postgres_network provider reads the
# delegated subnet from. Not the one the resources are created in.
aks_subscription_id = "8cbc6f36-7c56-4963-9d36-739db5d00b27"

# Nothing has created amp-prod-mi, so this repo does.
create_managed_identity = true

apim_subscription_id = "890625e2-7a8b-445c-81b4-8044a062cef3" # DTS-SPS-PROD
apim_resource_group  = "rg-sps-platform-prod"
apim_service_name    = "sps-api-mgmt-prod"

log_analytics_retention_days = 90
log_analytics_daily_quota_gb = 5

# Off while the apps are not deployed to prod (hmcts/cnp-flux-config#49633): with no pods the web
# health check and the no-telemetry alert would fire every 15 minutes. Turn back on at go-live.
service_alerts_enabled     = false
no_telemetry_alert_enabled = false

pgsql_version = "18"
