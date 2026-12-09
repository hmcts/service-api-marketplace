variable "product" {
  default = "amp"
}

variable "component" {}

variable "location" {
  default = "UK South"
}

variable "env" {}

variable "subscription" {}

variable "common_tags" {
  type = map(string)
}

variable "tenant_id" {}

variable "jenkins_AAD_objectId" {}

variable "team_contact" {
  default = "#amp-ci-alerts"
}

variable "managed_identity_object_id" {
  default = ""
}

variable "additional_managed_identities_access" {
  type    = list(string)
  default = []
}

variable "aks_subscription_id" {}

variable "pgsql_sku" {
  default = "GP_Standard_D2s_v3"
}

variable "pgsql_version" {
  default = "16"
}

variable "pgsql_subnet_suffix" {
  default = null
}

variable "pgsql_public_access" {
  default = false
}

variable "superseded_vault_id" {
  default = ""
}

variable "vault_name" {
  default = ""
}

# The SPS platform's subscription holding sps-api-mgmt-{env}, which the marketplace calls to issue
# subscription keys. Not aks_subscription_id: the instance belongs to another team and sits in a
# different subscription in every environment.
variable "apim_subscription_id" {
  default = ""
}

variable "apim_resource_group" {
  default = ""
}

variable "apim_service_name" {
  default = ""
}

# Whichever amp repo applies first in an environment creates the product-wide identity; the rest
# read it. sandbox, aat and demo were created by amp-try-it-now, so this stays false there. The
# module creates it when true, and attaches its own access policy with count rather than the
# for_each that cannot take a principal id created in the same apply.
variable "create_managed_identity" {
  default = false
}

variable "log_analytics_retention_days" {
  default = 30
}

variable "log_analytics_daily_quota_gb" {
  default = 1
}

variable "service_alerts_enabled" {
  description = "Whether the service alerts post to the team Slack channel"
  default     = false
}

variable "no_telemetry_alert_enabled" {
  description = "Whether to alert when the web or the service sends no telemetry; only where both already send it"
  default     = false
}

variable "alert_only_in_cluster_hours" {
  description = "Only raise the web-unreachable and no-telemetry alerts while the platform runs non-prod clusters (weekdays 07:00 to 19:00 UTC)"
  default     = false
}

variable "alert_limit_reached" {
  description = "Create the App Insights daily cap alert as a log search alert, where the subscription has used its 100 activity log alerts"
  default     = false
}

variable "entra_secret_writer_object_id" {
  description = "Object ID of the hmcts/external-entra-id pipeline identity that writes Entra app secrets into this vault. Empty means none."
  default     = ""
}
