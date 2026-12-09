# ─── Variables injected automatically by the HMCTS GitHub Actions reusable workflow ───
#
# terraform-deploy-openid passes these with -var regardless of whether the configuration uses
# them, so they must be declared or every plan fails on an undeclared variable.

variable "env" {
  type        = string
  description = "Environment name, injected by CI (e.g. sbox, aat)."
  default     = ""
}

variable "product" {
  type        = string
  description = "Product name, injected by CI."
  default     = ""
}

variable "subscription" {
  type        = string
  description = "Azure subscription ID, injected by CI."
  default     = ""
}

variable "aks_subscription_id" {
  type        = string
  description = "AKS subscription ID, injected by CI."
  default     = ""
}

variable "tenant_id" {
  type        = string
  description = "Azure tenant ID, injected by CI."
  default     = ""
}

variable "builtFrom" {
  type        = string
  description = "Repository reference, injected by CI."
  default     = ""
}

variable "ci_service_principal_object_id" {
  type        = string
  description = "CI service principal object ID, injected by CI."
  default     = ""
}

# Written into terraform.auto.tfvars rather than passed with -var, which is why its absence is a
# warning rather than the hard failure the variables above would cause. Declared to keep it out of
# every run's output; nothing here uses it, and the tags that matter are set by the Jenkins-side
# configuration in infrastructure/.
variable "common_tags" {
  type        = any
  description = "Common tags, injected by CI. Unused here."
  default     = {}
}

# ─── Module-specific variables ───

variable "api_mgmt_rg" {
  type        = string
  description = "Resource group name of the target APIM instance."
}

variable "api_mgmt_name" {
  type        = string
  description = "Name of the target APIM instance."
}

variable "apim_product" {
  description = "The product consumers subscribe to for the marketplace API."
  type = object({
    name                          = string
    description                   = optional(string)
    subscription_required         = optional(bool, true)
    subscriptions_limit           = optional(number, 20)
    approval_required             = optional(bool, true)
    published                     = optional(bool, true)
    product_access_control_groups = optional(list(string), [])
  })
}

variable "api" {
  description = "The marketplace API as registered in APIM. Operations come from the OpenAPI spec."
  type = object({
    openapi_spec_path = string

    # The backend's ingress, as cnp-flux-config's apps/amp/amp-marketplace/<env>.yaml sets it.
    # The backend serves from its root, so this is the bare host: APIM appends the operation
    # template to it.
    service_url = string

    name         = optional(string, "amp-marketplace")
    display_name = optional(string)
    path         = optional(string, "amp/marketplace")
    revision     = optional(string, "1")
    protocols    = optional(list(string), ["https"])
    api_type     = optional(string, "http")

    # Whether APIM demands an Ocp-Apim-Subscription-Key.
    subscription_required = optional(bool, true)

    # Operations carrying any of these tags are left out of the imported spec, so the gateway has
    # no route to them. "internal" is how the spec marks the /admin/** endpoints the Marketplace
    # Team's screens use - not part of the public API.
    exclude_tags = optional(list(string), ["internal"])

    # Adds Authorization and Accept header boxes to the portal's Try it (APIM import only).
    try_it_auth_headers = optional(bool, true)
  })
}

# ─── Entra validation ───
#
# The gateway checks the same token the backend does: the ID token web-api-marketplace signed the
# person in with, from the environment's External ID tenant. See policies/api-policy.xml.

variable "entra_tenant_id" {
  type        = string
  description = "External ID tenant that signs people in to the Marketplace in this environment."

  validation {
    condition     = length(var.entra_tenant_id) > 0
    error_message = "entra_tenant_id must be set."
  }
}

# Caught here rather than at the gateway. An empty audience renders an empty <audience/> element,
# which APIM accepts and which then matches nothing - every call 401s and nothing points at the
# missing value.
variable "entra_audience" {
  type        = string
  description = "web-api-marketplace's client ID in that tenant: the aud of the ID tokens it mints. Must equal the pod's ADMIN_AUTH_AUDIENCE."

  validation {
    condition     = can(regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", var.entra_audience))
    error_message = "entra_audience must be the bare client ID GUID, not api://<guid>."
  }
}
