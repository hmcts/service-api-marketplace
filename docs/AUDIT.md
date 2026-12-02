# Audit

The service records one audit entry for every consumer action that creates, changes, reveals or removes something, and for every admin read of other users' data: who did it, what to, and whether it worked. Entries are rows in the `audit_event` table in the marketplace database, kept for six years. The design decisions are on Confluence: [Audit design for the API Marketplace](https://hmcts.atlassian.net/wiki/spaces/AMP/pages/389775861/Audit+design+for+the+API+Marketplace).

## What is audited

| Action | Endpoint | Target | API |
|---|---|---|---|
| `USER_SIGNED_IN` | `POST /session` | Entra object id | |
| `CONSUMER_APPLICATION_CREATED` | `POST /applications` | client id | |
| `CONSUMER_APPLICATION_ROLES_GRANTED` | `POST /applications/{clientId}/roles` | client id | short code |
| `CONSUMER_APPLICATION_ROLES_REVOKED` | `DELETE /applications/{clientId}/roles/{api}` | client id | short code |
| `CONSUMER_APPLICATION_SECRET_REGENERATED` | `POST /applications/{clientId}/secret` | client id | |
| `CONSUMER_APPLICATION_DELETED` | `DELETE /applications/{clientId}` | client id | |
| `CONSUMER_SUBSCRIPTION_KEY_CREATED` | `POST /apim/subscription-keys` | subscription name | short code |
| `CONSUMER_SUBSCRIPTION_KEY_VALUE_READ` | `GET /apim/subscription-keys/{name}/values` | subscription name | |
| `CONSUMER_SUBSCRIPTION_KEY_DELETED` | `DELETE /apim/subscription-keys/{name}` | subscription name | |
| `CONSUMER_PRODUCTION_REQUEST_SUBMITTED` | `POST /production-requests` | request reference | |
| `CONSUMER_PRODUCTION_REQUEST_WITHDRAWN` | `DELETE /production-requests/{reference}` | request reference | |
| `ADMIN_USERS_LISTED` | `GET /admin/users`, `GET /admin/users/lookup` | | |
| `ADMIN_USER_VIEWED` | `GET /admin/users/{userId}`, `GET /admin/users/lookup/{userId}` | user id or Entra object id | |
| `ADMIN_APPLICATIONS_LISTED` | `GET /admin/applications` | | |
| `ADMIN_APPLICATION_VIEWED` | `GET /admin/applications/{applicationId}` | application id | |
| `ADMIN_PRODUCTION_REQUESTS_LISTED` | `GET /admin/production-requests` | | |
| `ADMIN_PRODUCTION_REQUEST_VIEWED` | `GET /admin/production-requests/{reference}` | request reference | |
| `ADMIN_AUDIT_EVENTS_VIEWED` | `GET /admin/audit-events` | the `actor` searched for, else the `target` | |
| `ADMIN_ACCESS_DENIED` | Any `/admin` path refused for a signed-in user without the admin role | | |

Reads that only list or show a user's own data are not audited.

## How it works

1. A controller method carries `@LogAudit(action = ..., target = ..., api = ..., actor = ...)`. `target`, `api` and `actor` are SpEL expressions over the method's arguments and its return value (`#result`).
2. `AuditAspect` evaluates them after the method runs and keeps the values on the request.
3. `AuditInterceptor.afterCompletion` hands them to `AuditWriter`, with the outcome taken from the HTTP status. It also runs when the request failed before or inside the controller. `AdminAccessDeniedHandler` does the same for admin refusals, which never reach a controller.
4. `AuditWriter` saves an `audit_event` row in its own transaction, so a change that rolled back still leaves its `FAILURE` entry. It then writes the same entry as a line on the `AUDIT` logger. The App Insights agent sends that line to `AppTraces`, kept for 90 days, so support can join an entry to the rest of its request by correlation id.
5. If the row cannot be saved, the error is logged and the `AUDIT` line carries `audit_saved=false`. That line is then the only copy, so look for these after a database incident.

An audit failure never changes the response. The insert runs before the response completes, so it adds one small insert to each audited request.

## The audit_event table

Created by `V1.035__create_audit_event.sql`.

| Column | Value |
|---|---|
| `occurred_at` | UTC time of the action |
| `action` | The `AuditAction` |
| `outcome` | `SUCCESS` for a 2xx status, otherwise `FAILURE` |
| `status` | The HTTP status |
| `actor_oid` | Entra object id of the user: `actor` when set, otherwise the signed-in caller |
| `target` | What was acted on (see the table above) |
| `endpoint` | Method and route template, e.g. `POST /apim/subscription-keys` |
| `api` | API short code, where relevant |
| `correlation_id` | `X-Correlation-Id` |

Keys, secrets, tokens, names, emails and request bodies are never recorded. There are no foreign keys, so an entry outlives the user, application or request it describes.

The table is append-only. Triggers refuse every `UPDATE`, every `TRUNCATE`, and any `DELETE` of a row younger than 2191 days (six years). A purge job can delete older rows with no switch to turn off. The triggers stop mistakes, not the table's owner, who could drop them in a migration. A separate insert-only database user for the app would close that gap.

Every environment keeps six years, test environments included. The volume is small, and one rule everywhere keeps the trigger the same in every database.

## Unused infrastructure

`infrastructure/audit.tf` and the `AppTraces` retention override in `infrastructure/app-insights.tf` are no longer used. Remove them only after cnp-flux-config stops mounting the `audit-ingestion-*` secrets.

## Reading the audit trail

Admins (the `amp_admin` app role) search it at `GET /admin/audit-events`, newest first:

| Parameter | Meaning |
|---|---|
| `actor` | Entra object id of the person who acted |
| `target` | Client id, subscription name, request reference, user id or object id |
| `action` | One `AuditAction` |
| `outcome` | `SUCCESS` or `FAILURE` |
| `from`, `to` | The window, ISO 8601. Defaults to the 30 days before now; at most 366 days |
| `page`, `size` | Zero-based page; up to 200 entries a page, 50 by default |

Each search is itself audited as `ADMIN_AUDIT_EVENTS_VIEWED`.

For the last 90 days, the `AUDIT` lines are also in App Insights. In the Log Analytics workspace:

```kusto
AppTraces
| where TimeGenerated > ago(7d) and Properties.LoggerName == "AUDIT"
| project TimeGenerated,
          action = tostring(Properties.audit_action),
          target = tostring(Properties.audit_target),
          outcome = tostring(Properties.audit_outcome),
          actor = tostring(Properties.audit_actor_oid),
          saved = tostring(Properties.audit_saved),
          correlationId = tostring(Properties["X-Correlation-Id"])
| order by TimeGenerated desc
```

Everything else in the request behind one entry:

```kusto
let id = "<correlation id>";
let ops = AppTraces | where TimeGenerated > ago(7d) and tostring(Properties["X-Correlation-Id"]) == id | distinct OperationId;
union AppTraces, AppRequests, AppDependencies, AppExceptions
| where TimeGenerated > ago(7d) and OperationId in (ops)
| project TimeGenerated, Type, Message, Name, ResultCode
| order by TimeGenerated asc
```

## Adding an audited endpoint

1. Add a value to `AuditAction`.
2. Annotate the controller method, for example:

   ```java
   @LogAudit(action = AuditAction.CONSUMER_APPLICATION_DELETED, target = "#clientId")
   ```

3. Add a case to `AuditIntegrationTest` that asserts the row and its fields.

## Tests

| Test | Covers |
|---|---|
| `AuditInterceptorTest` | Fields, outcome, actor fallback, the saved row, a failed save still logged as unsaved, MDC clean-up, a failed write not failing the request |
| `AuditAspectTest` | Expressions over arguments and the result, capture when the method throws, a bad expression not breaking the response |
| `LogAuditExpressionsTest` | Every `@LogAudit` expression parses |
| `AuditIntegrationTest` | Full requests: rows and lines for sign-in, failures and admin reads; the table refusing update, early delete and truncate; the admin search, its limits and its own audit entry |
