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

service_alerts_enabled     = true
no_telemetry_alert_enabled = true

pgsql_version = "18"
pgsql_sku     = "GP_Standard_D2ds_v5"
