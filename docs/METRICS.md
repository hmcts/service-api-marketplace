# Metrics

The custom metrics the web and the service send to Application Insights, and the panels of the API Marketplace Grafana dashboard that read them. Metrics are sent in every environment to Application Insights `amp-marketplace-<env>`; Try It Now panels read `amp-try-it-now-<env>`. Both store their data in the shared CNP Log Analytics workspace.

The dashboard is `API Marketplace`, in the `API Marketplace` folder of the AAT and prod Grafana, defined in [grafana-infrastructure](https://github.com/hmcts/grafana-infrastructure/tree/main/components/grafana-config/config) (`aat/` and `prod/`). The AAT dashboard has an Environment drop-down (sandbox, AAT, demo, prod); prod shows production only. Links and how to use it when investigating a problem are in the [Service Operations Guide](https://hmcts.atlassian.net/wiki/spaces/AMP/pages/401801622).

## Custom metrics

The service's Micrometer names arrive in Application Insights with dots replaced by underscores; the web's OpenTelemetry names keep their dots. Query them in `customMetrics` (App Insights) or `AppMetrics` (Log Analytics) by the stored name.

| Stored name | Emitted by | Type | Tags | What it counts |
|---|---|---|---|---|
| `amp_actions` (`amp.actions`) | service, `AuditInterceptor` via `ActionMetrics` | counter | `action` (an `AuditAction`), `outcome` | One per audited action, after the response is written (not `ADMIN_ACCESS_DENIED`, which is audited but not counted). `outcome` is `success` (2xx), `client_error` (4xx) or `server_error` (anything else). |
| `amp_dependency_calls` (`amp.dependency.calls`) | service, `DependencyMetrics` | timer | `system`, `operation`, `outcome` | One per call to Microsoft Graph, APIM management or GOV.UK Notify, with its duration. `valueCount` is the number of calls, `valueSum` the total milliseconds. |
| `amp.sign_in.successes` | web, `SecurityEvents.ts` | counter | `role` (`consumer`, `admin`) | Sign-ins that started a session. |
| `amp.sign_in.failures` | web, `SecurityEvents.ts` | counter | `reason` | Sign-ins that did not start a session. Also logged as a `SIGN_IN_FAILED` event. |

No tag carries a user, an email address, a token or a reference.

### `amp_dependency_calls` tags

`outcome` is the status from the upstream system, not the 502 the service returns: `success`, `not_found` (404), `client_error` (other 4xx), `server_error` (5xx), or `error` (no status, such as a timeout or a connection failure).

| `system` | `operation` |
|---|---|
| `graph` | `list_applications`, `find_application`, `create_application`, `delete_application`, `create_service_principal`, `find_service_principal`, `add_password`, `grant_role`, `revoke_role`, `list_role_assignments`, `get_api_roles` |
| `apim` | `list_subscriptions`, `get_subscription`, `create_subscription`, `get_keys`, `delete_subscription` |
| `notify` | `production_request_consumer`, `production_request_panel`, `production_request_marketplace`, `production_request_decision` (the email type) |

### `amp.sign_in.failures` reasons

`cancelled`, `state_mismatch`, `token_exchange_failed`, `token_rejected`, `user_not_saved`, `session_not_started`.

### Standard metrics used by the dashboard

| Stored name | Emitted by | What it shows |
|---|---|---|
| `process_cpu_usage` | service (Micrometer) | CPU used by the service process, 0 to 1 |
| `hikaricp_connections_active` | service (Micrometer) | Database connections in use |

## Dashboard panels

`$__timeFilter` and `$__interval` are Grafana's time range and bucket size; `${env:text}` is the Environment drop-down. The queries below are from the AAT dashboard; the prod dashboard has the same rows and panels.

### Traffic and errors

**Requests, server errors and response time** (table)

```kusto
requests
| where $__timeFilter(timestamp)
| where url !has "/health"
| summarize Requests = count(), ServerErrors = countif(toint(resultCode) >= 500), P95Ms = round(percentile(duration, 95)) by App = cloud_RoleName
| extend ErrorRatePercent = round(100.0 * ServerErrors / Requests, 2)
| project App, Requests, ServerErrors, ErrorRatePercent, P95Ms
```

**Requests** (timeseries)

```kusto
requests
| where $__timeFilter(timestamp)
| where url !has "/health"
| summarize Requests = count() by cloud_RoleName, bin(timestamp, $__interval)
| order by timestamp asc
```

**Server errors (5xx)** (timeseries)

```kusto
requests
| where $__timeFilter(timestamp)
| where url !has "/health" and toint(resultCode) >= 500
| summarize ServerErrors = count() by cloud_RoleName, bin(timestamp, $__interval)
| order by timestamp asc
```

### User actions and sign-in

**Actions by outcome** (table)

```kusto
customMetrics
| where $__timeFilter(timestamp)
| where name == "amp_actions"
| summarize Count = sum(valueSum) by Action = tostring(customDimensions.action), Outcome = tostring(customDimensions.outcome)
| evaluate pivot(Outcome, sum(Count))
```

**Sign-ins by role** (piechart)

```kusto
customMetrics
| where $__timeFilter(timestamp)
| where name == "amp.sign_in.successes"
| summarize SignIns = sum(valueSum) by Role = tostring(customDimensions.role)
```

### Microsoft Graph, APIM and GOV.UK Notify

**Steps by outcome** (table)

```kusto
customMetrics
| where $__timeFilter(timestamp)
| where name == "amp_dependency_calls"
| summarize Calls = sum(valueCount), AverageMs = round(sum(valueSum) / sum(valueCount), 1) by System = tostring(customDimensions.system), Operation = tostring(customDimensions.operation), Outcome = tostring(customDimensions.outcome)
| order by System asc, Operation asc, Outcome asc
```

**Failed steps** (timeseries)

```kusto
customMetrics
| where $__timeFilter(timestamp)
| where name == "amp_dependency_calls" and tostring(customDimensions.outcome) !in ("success", "not_found")
| summarize Failed = sum(valueCount) by Operation = tostring(customDimensions.operation), bin(timestamp, $__interval)
| order by timestamp asc
```

**GOV.UK Notify: emails by type and outcome** (table)

```kusto
customMetrics
| where $__timeFilter(timestamp)
| where name == "amp_dependency_calls" and tostring(customDimensions.system) == "notify"
| summarize Emails = sum(valueCount), AverageMs = round(sum(valueSum) / sum(valueCount), 1), MaxMs = round(max(valueMax), 1) by EmailType = tostring(customDimensions.operation), Outcome = tostring(customDimensions.outcome)
| order by EmailType asc, Outcome asc
```

**GOV.UK Notify: emails by outcome** (timeseries)

```kusto
customMetrics
| where $__timeFilter(timestamp)
| where name == "amp_dependency_calls" and tostring(customDimensions.system) == "notify"
| summarize Emails = sum(valueCount) by Outcome = tostring(customDimensions.outcome), bin(timestamp, $__interval)
| order by timestamp asc
```

### Audit and service health

**Audit entries not saved** (timeseries)

```kusto
exceptions
| where $__timeFilter(timestamp)
| where tostring(customDimensions["Logger Message"]) startswith "Audit entry not saved"
| summarize NotSaved = count() by bin(timestamp, $__interval)
| order by timestamp asc
```

**CPU (%)** (timeseries)

```kusto
customMetrics
| where $__timeFilter(timestamp)
| where cloud_RoleName == "amp-marketplace" and name == "process_cpu_usage"
| summarize CpuPercent = round(100 * avg(valueSum / valueCount), 1) by bin(timestamp, $__interval)
| order by timestamp asc
```

**Database connections in use** (timeseries)

```kusto
customMetrics
| where $__timeFilter(timestamp)
| where cloud_RoleName == "amp-marketplace" and name == "hikaricp_connections_active"
| summarize Active = max(valueMax) by bin(timestamp, $__interval)
| order by timestamp asc
```

**Top exceptions** (table)

```kusto
exceptions
| where $__timeFilter(timestamp)
| summarize Count = count() by App = cloud_RoleName, ExceptionType = type
| top 10 by Count
```

### Try It Now

**Try It Now: requests, failures and response time by API** (table)

```kusto
app("amp-try-it-now-${env:text}").requests
| where $__timeFilter(timestamp)
| where url !has "/health"
| extend Path = tostring(parse_url(url).Path)
| extend Api = iff(Path startswith "/oauth2" or Path startswith "/.well-known", "demo-token", tostring(split(Path, "/")[1]))
| summarize Requests = count(), ClientErrors = countif(toint(resultCode) between (400 .. 499)), ServerErrors = countif(toint(resultCode) >= 500), P95Ms = round(percentile(duration, 95)) by Api
| extend ServerErrorRatePercent = round(100.0 * ServerErrors / Requests, 2)
| project Api, Requests, ClientErrors, ServerErrors, ServerErrorRatePercent, P95Ms
| order by Requests desc
```

**Try It Now: requests by API** (timeseries)

```kusto
app("amp-try-it-now-${env:text}").requests
| where $__timeFilter(timestamp)
| where url !has "/health"
| extend Path = tostring(parse_url(url).Path)
| extend Api = iff(Path startswith "/oauth2" or Path startswith "/.well-known", "demo-token", tostring(split(Path, "/")[1]))
| summarize Requests = count() by Api, bin(timestamp, $__interval)
| order by timestamp asc
```

**Try It Now: responses by outcome** (timeseries)

```kusto
app("amp-try-it-now-${env:text}").requests
| where $__timeFilter(timestamp)
| where url !has "/health"
| extend Path = tostring(parse_url(url).Path)
| extend Api = iff(Path startswith "/oauth2" or Path startswith "/.well-known", "demo-token", tostring(split(Path, "/")[1]))
| extend Code = toint(resultCode)
| extend Outcome = case(Code < 400, "Success", Code in (401, 403), "Not authorised (401/403)", Code == 404, "Not found (404)", Code == 429, "Rate limited (429)", Code < 500, "Other client error (4xx)", "Server error (5xx)")
| summarize Responses = count() by Outcome, bin(timestamp, $__interval)
| order by timestamp asc
```

**Try It Now: response time p95 (ms) by API** (timeseries)

```kusto
app("amp-try-it-now-${env:text}").requests
| where $__timeFilter(timestamp)
| where url !has "/health"
| extend Path = tostring(parse_url(url).Path)
| extend Api = iff(Path startswith "/oauth2" or Path startswith "/.well-known", "demo-token", tostring(split(Path, "/")[1]))
| summarize P95Ms = percentile(duration, 95) by Api, bin(timestamp, $__interval)
| order by timestamp asc
```

**Try It Now: top exceptions** (table)

```kusto
app("amp-try-it-now-${env:text}").exceptions
| where $__timeFilter(timestamp)
| summarize Count = count() by ExceptionType = type
| top 10 by Count
```
