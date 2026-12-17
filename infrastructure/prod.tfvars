# Holds the VNet the Postgres subnet comes from, not the resources
aks_subscription_id = "8cbc6f36-7c56-4963-9d36-739db5d00b27"

# Nothing has created amp-prod-mi, so this repo does.
create_managed_identity = true

apim_subscription_id = "890625e2-7a8b-445c-81b4-8044a062cef3" # DTS-SPS-PROD
apim_resource_group  = "rg-sps-platform-prod"
apim_service_name    = "sps-api-mgmt-prod"

log_analytics_retention_days = 90
log_analytics_daily_quota_gb = 5

# The apps are not deployed in prod yet, so the alerts are kept but switched off.
# The resource group's delete lock stops them being removed. Remove alerts_paused at go-live.
service_alerts_enabled     = true
no_telemetry_alert_enabled = true
alerts_paused              = true

pgsql_version = "18"
pgsql_sku     = "GP_Standard_D2ds_v5"
