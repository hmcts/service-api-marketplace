aks_subscription_id = "96c274ce-846d-4e48-89a7-d528432298a7"
pgsql_sku           = "GP_Standard_D2ds_v5"
pgsql_subnet_suffix = "expanded"

apim_subscription_id = "70bea6e3-384f-4cf4-b551-743a78d716cd"
apim_resource_group  = "rg-sps-platform-aat"
apim_service_name    = "sps-api-mgmt-aat"

superseded_vault_id = "/subscriptions/1c4f0704-a29e-403d-b719-b90c34ef14c9/resourceGroups/amp-marketplace-aat/providers/Microsoft.KeyVault/vaults/amp-aat"

# Outside prod the cluster is shut down overnight and at weekends, when these would otherwise fire every 15 minutes.
service_alerts_enabled      = true
no_telemetry_alert_enabled  = true
alert_only_in_cluster_hours = true

pgsql_version = "18"
