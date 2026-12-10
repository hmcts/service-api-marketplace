# APIM registration

Registers the marketplace backend with the HMCTS Shared Platform Services APIM, in the same way
amp-try-it-now registers its sandboxes. Applied by `.github/workflows/terraform-apim.yaml`, not by
the CNP Jenkins pipeline: that pipeline owns `infrastructure/`, a different configuration with a
different backend.

The reusable workflow derives the state key from the repository name,
`service-api-marketplace/<env>/terraform.tfstate`, in the SPS platform's state account.

| | |
|---|---|
| Product | `amp-marketplace` |
| API | `amp-marketplace`, display name from the spec's `info.title` |
| Gateway path | `amp/marketplace` |
| Backend | `https://amp-marketplace.<env>.platform.hmcts.net` (the flux `ingressHost`) |
| Environments | sbox, aat (approval-gated), demo, ithc |

## What is published

`../infrastructure/amp/specs/api-marketplace.openapi.yml`, the contract the controllers are
generated from, minus every operation tagged `internal`. That leaves out the `/admin/**`
endpoints the Marketplace Team's screens use, so the gateway has no route to them. Change
`api.exclude_tags` to alter this.

## Token validation

Every operation needs a bearer token except the four the backend also leaves open: `GET /`,
`/api/health`, `/catalogue` and `/catalogue/{shortCode}`. The gateway checks what the backend
checks (`AdminAuthProperties`, `EntraTokenDecoder.forCallers`):

* the issuer and signing keys of the environment's External ID tenant, at `ciamlogin.com`. Try It
  Now's policy uses `login.microsoftonline.com`, and copying it would reject every Marketplace
  token.
* audience `entra_audience`: web-api-marketplace's client ID. The token is the ID token the web
  app signed the person in with, so its `aud` is the web app. This must equal the pod's
  `ADMIN_AUTH_AUDIENCE`. If the two drift, the call fails at one layer or the other, and the two
  401s look the same from outside.
* an `oid` claim.

No role is required, because the only endpoints that need `amp_admin` are not published.

The web app itself does not go through APIM. It calls the backend in-cluster
(`API_URL: http://amp-marketplace-java`), so nothing here changes its behaviour.

## Two applies per environment, the first time

APIM attaches the `administrators` group to a product as soon as the product is created, before
Terraform manages that association. So the first apply creates the product and then fails on the
group. Add the id from the error to `imports.tf` and apply again.

## Prerequisites that are not in this repository

1. **A federated credential** on each environment's DTS AMP deploy app for
   `repo:hmcts@22817111/service-api-marketplace@1316962473` (`pull_request` and
   `ref:refs/heads/master`), in hmcts/azure-github-federation-config, alongside amp-try-it-now's:
   DTS AMp Sandbox, Staging, Demo and ITHC.
2. **The `AZURE_*` repository variables**: `AZURE_CLIENT_ID_<ENV>`, `AZURE_SUBSCRIPTION_<ENV>` and
   `AZURE_SUBSCRIPTION_ID_<ENV>` for SBOX, AAT, DEMO and ITHC, with the same values amp-try-it-now uses.
   `TFSTATE_STORAGE_ACCOUNT_NONPROD` is an organisation variable and is inherited.
3. **Reviewers on the `aat` GitHub environment**, which gates the aat apply.

Without the first two, every run fails at Azure login before any Terraform is evaluated.
