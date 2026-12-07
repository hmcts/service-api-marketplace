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
  # Outside prod the platform shuts AKS down from 20:00 to 06:30 and at weekends, so an app that is down then
  # is expected. 07:00 to 19:00 UTC, Monday to Friday, sits inside cluster hours in both GMT and BST.
  cluster_hours = var.alert_only_in_cluster_hours ? "| where dayofweek(now()) between (1d .. 5d) and hourofday(now()) between (7 .. 18)" : ""

  web_host          = var.env == "prod" ? "amp-marketplace-web.platform.hmcts.net" : "amp-marketplace-web.${var.env}.platform.hmcts.net"
  web_health_test   = "${var.product}-${var.component}-${var.env}-web-health"
  monitored_app_ids = ["amp-marketplace", "amp-marketplace-web"]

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
    web-unreachable = {
      description = "The web health check failed from at least two test locations in 15 minutes."
      severity    = 1
      query       = <<-EOT
        availabilityResults
        | where name == "${local.web_health_test}"
        | summarize FailedLocations = dcountif(location, success == false)
        | where FailedLocations >= 2
        ${local.cluster_hours}
      EOT
    }
  }

  # Fires for each app that has sent nothing in 15 minutes: its metrics report every minute whether or not
  # anyone is using it, so silence means it is down.
  telemetry_alerts = {
    no-telemetry = {
      description = "The web or the service has sent no telemetry for 15 minutes."
      severity    = 1
      query       = <<-EOT
        datatable(App: string) ${jsonencode(local.monitored_app_ids)}
        | join kind = leftanti (union requests, customMetrics, traces | distinct App = cloud_RoleName) on App
        ${local.cluster_hours}
      EOT
    }
  }
}

resource "azurerm_application_insights_standard_web_test" "web_health" {
  count = var.service_alerts_enabled ? 1 : 0

  name                    = local.web_health_test
  resource_group_name     = azurerm_resource_group.rg.name
  location                = var.location
  application_insights_id = module.application_insights.id
  description             = "GET /health on the web from three locations every 5 minutes."
  frequency               = 300
  timeout                 = 30
  enabled                 = true
  retry_enabled           = true
  geo_locations           = ["emea-gb-db3-azr", "emea-ru-msa-edge", "emea-nl-ams-azr"]

  request {
    url = "https://${local.web_host}/health"
  }

  validation_rules {
    expected_status_code        = 200
    ssl_check_enabled           = true
    ssl_cert_remaining_lifetime = 7
  }

  tags = merge(local.tags, { "hidden-link:${module.application_insights.id}" = "Resource" })
}

resource "azurerm_monitor_scheduled_query_rules_alert_v2" "service" {
  for_each = merge(
    var.service_alerts_enabled ? local.service_alerts : {},
    var.no_telemetry_alert_enabled ? local.telemetry_alerts : {},
  )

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
