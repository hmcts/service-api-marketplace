# Holds the VNet the Postgres subnet comes from, not the resources
aks_subscription_id = "b72ab7b7-723f-4b18-b6f6-03b0f2c6a1bb"
pgsql_sku           = "B_Standard_B1ms"
# Vault names abbreviate sandbox to sbox
vault_name = "amp-marketplace-sbox"

apim_subscription_id = "bd2864ed-4f3e-45ed-9c6a-8d179674bab1" # DTS-SPS-SBOX
apim_resource_group  = "rg-sps-platform-sbox"
apim_service_name    = "sps-api-mgmt-sbox"

pgsql_version = "18"

# Non-prod clusters stop overnight and at weekends
service_alerts_enabled      = true
no_telemetry_alert_enabled  = true
alert_only_in_cluster_hours = true
