# Holds the audit table; application telemetry goes to the shared hmcts-<env> workspace.
resource "azurerm_log_analytics_workspace" "this" {
  name                = "${var.product}-${var.component}-${var.env}"
  location            = var.location
  resource_group_name = azurerm_resource_group.rg.name
  sku                 = "PerGB2018"
  retention_in_days   = var.log_analytics_retention_days
  daily_quota_gb      = var.log_analytics_daily_quota_gb
  tags                = local.tags
}

module "application_insights" {
  source = "git@github.com:hmcts/terraform-module-application-insights?ref=5.x"

  env                  = var.env
  product              = var.product
  override_name        = "${var.product}-${var.component}-${var.env}"
  resource_group_name  = azurerm_resource_group.rg.name
  location             = var.location
  application_type     = "java"
  sampling_percentage  = 100
  daily_data_cap_in_gb = var.log_analytics_daily_quota_gb
  common_tags          = local.tags
}

moved {
  from = azurerm_application_insights.this
  to   = module.application_insights.azurerm_application_insights.this
}

# Keeps audit retention until every environment sends audit to AmpAudit_CL (audit.tf).
resource "azurerm_log_analytics_workspace_table" "app_traces" {
  workspace_id            = azurerm_log_analytics_workspace.this.id
  name                    = "AppTraces"
  retention_in_days       = var.log_analytics_retention_days
  total_retention_in_days = var.audit_retention_days
}

# Whole agent config as one secret, so each environment points APPLICATIONINSIGHTS_CONFIGURATION_FILE at its own mount path.
resource "azurerm_key_vault_secret" "app_insights_config" {
  name = "app-insights-config"
  value = jsonencode({
    connectionString = module.application_insights.connection_string
    role             = { name = "${var.product}-${var.component}" }
    sampling = {
      # Audit lines ride on request telemetry, so nothing may be sampled out.
      percentage = 100
      overrides = concat([{
        telemetryType = "request"
        attributes    = [{ key = "http.url", value = "https?://[^/]+/health.*", matchType = "regexp" }]
        percentage    = 1
        }], var.audit_in_own_table ? [{
        # Audit lines already go to AmpAudit_CL (audit.tf); the agent would copy them to AppTraces
        # too. A line that could not be sent carries unsent_audit_* instead, so it is kept.
        telemetryType = "trace"
        attributes    = [{ key = "audit_action", value = ".+", matchType = "regexp" }]
        percentage    = 0
      }] : [])
    }
  })
  key_vault_id = module.vault.key_vault_id
  depends_on   = [module.vault]
}

# web-api-marketplace reads this vault and sends its telemetry here too, under its own role name.
resource "azurerm_key_vault_secret" "app_insights_connection_string" {
  name         = "app-insights-connection-string"
  value        = module.application_insights.connection_string
  key_vault_id = module.vault.key_vault_id
  depends_on   = [module.vault]
}
