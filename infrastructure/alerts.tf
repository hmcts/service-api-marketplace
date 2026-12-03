data "azurerm_key_vault_secret" "alerts_slack_email" {
  name         = "alerts-slack-email"
  key_vault_id = module.vault.key_vault_id
}

# Emails the team Slack channel, which posts each alert there.
resource "azurerm_monitor_action_group" "slack" {
  name                = "${var.product}-${var.component}-${var.env}-slack"
  resource_group_name = azurerm_resource_group.rg.name
  short_name          = "amp-${substr(var.env, 0, 4)}"

  email_receiver {
    name                    = "amp-ci-alerts"
    email_address           = data.azurerm_key_vault_secret.alerts_slack_email.value
    use_common_alert_schema = true
  }

  tags = local.tags
}

locals {
  # Each query returns rows only while its condition holds.
  service_alerts = {
    server-errors = {
      description = "More than 5% of web or service requests failed with a server error in 15 minutes."
      severity    = 2
      query       = <<-EOT
        requests
        | where url !has "/health"
        | summarize Total = count(), Errors = countif(toint(resultCode) >= 500)
        | where Total >= 20 and Errors * 100.0 / Total > 5
      EOT
    }
    dependency-failures = {
      description = "A Microsoft Graph or APIM step failed in the last 15 minutes."
      severity    = 2
      query       = <<-EOT
        customMetrics
        | where name == "amp_dependency_calls"
        | where tostring(customDimensions.outcome) in ("client_error", "server_error", "error")
        | summarize Failed = sum(valueCount) by Operation = tostring(customDimensions.operation)
      EOT
    }
    audit-not-saved = {
      description = "An audit entry could not be saved."
      severity    = 1
      query       = <<-EOT
        exceptions
        | where tostring(customDimensions["Logger Message"]) startswith "Audit entry not saved"
      EOT
    }
  }
}

resource "azurerm_monitor_scheduled_query_rules_alert_v2" "service" {
  for_each = var.service_alerts_enabled ? local.service_alerts : {}

  name                 = "${var.product}-${var.component}-${var.env}-${each.key}"
  description          = each.value.description
  resource_group_name  = azurerm_resource_group.rg.name
  location             = var.location
  scopes               = [module.application_insights.id]
  severity             = each.value.severity
  evaluation_frequency = "PT15M"
  window_duration      = "PT15M"

  criteria {
    query                   = each.value.query
    time_aggregation_method = "Count"
    operator                = "GreaterThan"
    threshold               = 0

    failing_periods {
      minimum_failing_periods_to_trigger_alert = 1
      number_of_evaluation_periods             = 1
    }
  }

  action {
    action_groups = [azurerm_monitor_action_group.slack.id]
  }

  tags = local.tags
}
