# The subscription holding cft-ithc-vnet, which the postgres_network provider reads the
# delegated subnet from. Not the one the resources are created in (DCD-CNP-QA).
aks_subscription_id = "62864d44-5da9-4ae9-89e7-0cf33942fa09" # DCD-CFTAPPS-ITHC
# The plain postgresql subnet in cft-ithc-vnet is a /25 already shared by 54 servers.
pgsql_subnet_suffix = "expanded"

apim_subscription_id = "3939bf63-a2a9-404f-a023-0d21f1f14548" # DTS-SPS-ITHC
apim_resource_group  = "rg-sps-platform-ithc"
apim_service_name    = "sps-api-mgmt-ithc"

# DCD-CNP-QA already has 89 of its 100 activity log alerts.
alert_limit_reached = true

pgsql_version = "18"
pgsql_sku     = "GP_Standard_D2ds_v5"
