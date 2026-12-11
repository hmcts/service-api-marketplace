# Holds the VNet the Postgres subnet comes from, not the resources
aks_subscription_id = "8a07fdcd-6abd-48b3-ad88-ff737a4b9e3c" # DCD-CFTAPPS-TEST
# As in ITHC, Postgres goes in the expanded subnet rather than the shared /25.
pgsql_subnet_suffix = "expanded"

apim_subscription_id = "4e0267c8-d18a-460b-8707-496f0b36954d" # DTS-SPS-PERFTEST
apim_resource_group  = "rg-sps-platform-perftest"
apim_service_name    = "sps-api-mgmt-perftest"

# The daily cap alert as a log search alert, as in ITHC and demo, so it does not need one of the
# subscription's 100 activity log alerts.
alert_limit_reached = true

pgsql_version = "18"
pgsql_sku     = "GP_Standard_D2ds_v5"

# The first perftest build made amp-flexible-perftest on the plain postgresql subnet, before this file
# existed. Moving it to the expanded subnet replaces the server, and the module creates the new one
# first, so it needs a different name.
pgsql_name = "amp-flexible-pg18"
