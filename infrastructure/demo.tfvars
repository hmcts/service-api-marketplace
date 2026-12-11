# Holds the VNet the Postgres subnet comes from, not the resources
aks_subscription_id = "d025fece-ce99-4df2-b7a9-b649d3ff2060"

apim_subscription_id = "058bf954-ac1f-462b-bca4-42a30314bd74" # DTS-SPS-DEMO
apim_resource_group  = "rg-sps-platform-demo"
apim_service_name    = "sps-api-mgmt-demo"

alert_limit_reached = true

pgsql_version = "18"
pgsql_sku     = "GP_Standard_D2ds_v5"

# Non-prod clusters stop overnight and at weekends
service_alerts_enabled      = true
no_telemetry_alert_enabled  = true
alert_only_in_cluster_hours = true
