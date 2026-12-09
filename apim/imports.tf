# APIM adds the administrators group to a product the moment it is created, before Terraform gets
# to manage that association. So the first apply in each environment creates the product, then
# fails on the group it did not create:
#
#   Error: a resource with the ID ".../products/amp-marketplace/groups/administrators" already
#   exists - to be managed via Terraform this resource needs to be imported into the State
#
# THE MAP IS EMPTY, AND HAS TO BE ON THE FIRST APPLY. An import block naming an object that does
# not exist yet fails at plan, so an entry cannot be written ahead of time. Apply (creates the
# product, fails on the group), add the entry below with the id from the error, apply again.
# Two applies, once per environment; amp-try-it-now's apim/imports.tf went through the same.
#
# Keyed on the APIM instance name, so each entry is inert everywhere else.
locals {
  administrators_product_group_ids = {
    # "sps-api-mgmt-sbox" = "/subscriptions/bd2864ed-4f3e-45ed-9c6a-8d179674bab1/resourceGroups/rg-sps-platform-sbox/providers/Microsoft.ApiManagement/service/sps-api-mgmt-sbox/products/amp-marketplace/groups/administrators"
  }

  administrators_to_import = contains(keys(local.administrators_product_group_ids), var.api_mgmt_name) ? toset(["administrators"]) : toset([])
}

import {
  for_each = local.administrators_to_import
  to       = module.product.azurerm_api_management_product_group.access_control_groups[each.value]
  id       = local.administrators_product_group_ids[var.api_mgmt_name]
}
