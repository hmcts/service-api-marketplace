locals {
  # The same contract the controllers are generated from (build.gradle's openApiGenerate), so
  # what APIM publishes cannot drift from what the service implements.
  spec = yamldecode(file(var.api.openapi_spec_path))

  http_methods = ["get", "put", "post", "delete", "patch", "head", "options"]

  # Declared only in the copy imported into APIM, so the portal's Try it shows them as pre-filled
  # boxes. The spec itself is untouched.
  try_it_headers = [
    {
      name        = "Authorization"
      in          = "header"
      required    = true
      description = "Bearer token: the ID token the API Marketplace web app signed you in with."
      schema      = { type = "string", default = "Bearer <id_token>" }
    },
    {
      name     = "Accept"
      in       = "header"
      required = false
      schema   = { type = "string", default = "application/json" }
    },
  ]

  # Every operation except those tagged with one of exclude_tags, with the Try it headers added
  # where enabled. Filtering rather than branching keeps one code path: with the flag off the
  # header comprehension yields [] and concat is a no-op.
  published_operations = {
    for path, item in local.spec.paths : path => {
      for method, operation in item : method => merge(operation, {
        parameters = concat(
          try(operation.parameters, []),
          [for header in local.try_it_headers : header if var.api.try_it_auth_headers],
        )
      })
      if contains(local.http_methods, method) && length(setintersection(try(operation.tags, []), var.api.exclude_tags)) == 0
    }
  }

  # A path whose every operation was excluded is dropped whole. Path-level keys (parameters,
  # summary) are kept for the paths that remain.
  published_paths = {
    for path, operations in local.published_operations : path => merge(
      { for key, value in local.spec.paths[path] : key => value if !contains(local.http_methods, key) },
      operations
    )
    if length(operations) > 0
  }

  # Tags no remaining operation uses would show as empty sections in the portal.
  published_tag_names = toset(flatten([
    for path, operations in local.published_operations : [for operation in values(operations) : try(operation.tags, [])]
  ]))

  display_name = coalesce(var.api.display_name, try(local.spec.info.title, null), var.api.name)

  import_spec = yamlencode(merge(local.spec, {
    info  = merge(local.spec.info, { title = local.display_name })
    tags  = [for tag in try(local.spec.tags, []) : tag if contains(local.published_tag_names, tag.name)]
    paths = local.published_paths
  }))

  # The first paragraph of the spec's description, unless the product overrides it. The spec
  # writes it as a folded scalar (>-), which joins each paragraph's lines with spaces and separates
  # paragraphs with a single newline, so the first line is the first paragraph.
  product_description = try(coalesce(
    var.apim_product.description,
    trimspace(split("\n", trimspace(local.spec.info.description))[0])
  ), null)
}

module "api" {
  source = "git::https://github.com/hmcts/cnp-module-api-mgmt-api.git?ref=master"

  api_mgmt_rg   = var.api_mgmt_rg
  api_mgmt_name = var.api_mgmt_name

  product_id = module.product.product_id

  name         = var.api.name
  display_name = local.display_name
  path         = var.api.path
  revision     = var.api.revision

  protocols             = var.api.protocols
  service_url           = var.api.service_url
  subscription_required = var.api.subscription_required
  api_type              = var.api.api_type

  swagger_url    = local.import_spec
  content_format = "openapi"
}

# Validates the caller's Entra ID token before anything reaches the backend. policies/api-policy.xml
# explains which operations are exempt and why.
resource "azurerm_api_management_api_policy" "api_policy" {
  api_name            = module.api.name
  api_management_name = var.api_mgmt_name
  resource_group_name = var.api_mgmt_rg

  xml_content = templatefile("${path.module}/policies/api-policy.xml", {
    entra_tenant_id = var.entra_tenant_id
    entra_audience  = var.entra_audience
    counter_key     = var.api.name
  })

  depends_on = [module.api]
}
