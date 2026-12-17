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

# Overrides the server's base name (the module appends -{env}). Only for an environment whose
# server has to be replaced: the module creates the new server before destroying the old one,
# so the two must not share a name.
variable "pgsql_name" {
  default = ""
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

# APIM sits in another team's subscription, not aks_subscription_id
variable "apim_subscription_id" {
  default = ""
}

variable "apim_resource_group" {
  default = ""
}

variable "apim_service_name" {
  default = ""
}

# The first amp component to apply in an environment creates the shared identity; the rest read it.
# When true, the access policy uses count, as for_each can't take a principal id from the same apply.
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

variable "alerts_paused" {
  description = "Keep the alert rules and the web health test but switch them off, for an environment where the apps are not deployed yet"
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
