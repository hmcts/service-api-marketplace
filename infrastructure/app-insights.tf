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
  alert_limit_reached  = var.alert_limit_reached
  common_tags          = local.tags
}

moved {
  from = azurerm_application_insights.this
  to   = module.application_insights.azurerm_application_insights.this
}

# The resource group lock refuses deletes, and the table still holds audit records, so stop
# managing the old audit ingestion resources instead of destroying them.
removed {
  from = azurerm_log_analytics_workspace_table_custom_log.audit

  lifecycle {
    destroy = false
  }
}

removed {
  from = azurerm_monitor_data_collection_rule.audit

  lifecycle {
    destroy = false
  }
}

removed {
  from = azurerm_role_assignment.audit_publisher

  lifecycle {
    destroy = false
  }
}

# Whole agent config as one secret, so each environment points APPLICATIONINSIGHTS_CONFIGURATION_FILE at its own mount path.
resource "azurerm_key_vault_secret" "app_insights_config" {
  name = "app-insights-config"
  value = jsonencode({
    connectionString = module.application_insights.connection_string
    role             = { name = "${var.product}-${var.component}" }
    sampling = {
      percentage = 100
      overrides = [{
        telemetryType = "request"
        attributes    = [{ key = "http.url", value = "https?://[^/]+/health.*", matchType = "regexp" }]
        percentage    = 1
      }]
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
