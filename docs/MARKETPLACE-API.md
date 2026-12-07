# Marketplace API

Twenty operations across fifteen paths. The machine-readable version is
[`infrastructure/amp/specs/api-marketplace.openapi.yml`](../infrastructure/amp/specs/api-marketplace.openapi.yml);
this is the same thing at a glance.

The spec is the source of truth for the code too: the build generates a Spring interface per tag
from it, and each controller implements one, so an operation that differs between the two fails to
compile. `/notify-test` is the exception, temporary and left out of the spec on purpose.

A signed-in person registers an application and receives a Client ID, a Client Secret and one APIM
subscription key per API, which together get them through the gateway.

## Service

| Method | Path | Returns |
|---|---|---|
| GET | `/` | 200 |
| GET | `/api/health` | 200 |

## Session

| Method | Path | Request | Returns |
|---|---|---|---|
| POST | `/session` | `objectId`, `email`, `name` | 200 400 403 409 |

The only write with no `requestingUserId`, because it is what establishes the user. The web app
signs the person in against Entra, parses the token and posts the claims; this upserts on the Entra
object id and returns the long id and `userReference`.

## Users

| Method | Path | Returns | |
|---|---|---|---|
| GET | `/admin/users/lookup` | 200 400 403 404 | Admins only. Everyone who has signed in, oldest first |
| GET | `/admin/users/lookup/{userId}` | 200 400 403 404 | Admins only. Row id or Entra object id, whichever you have |

Deliberately not user-scoped: a marketplace user can see the others. A user exists only by having
signed in, and no environment but sbox allows a database connection, so without this there is no
way to answer "is this person registered" - which is the first question whenever a call comes back
*Sign in again*. No secrets: the same fields `/session` already returns.

`{userId}` takes either identifier because debugging starts from whichever one you happen to be
holding. All digits is the row id; anything else is an Entra object id.

## Applications

Every one carries `requestingUserId` — the caller's Entra object id, in the header.

| Method | Path | Returns | |
|---|---|---|---|
| GET | `/applications` | 200 400 404 | The list, from stored data alone |
| POST | `/applications` | 201 400 404 409 502 503 | 409 is a duplicate appname |
| GET | `/applications/{clientId}` | 200 400 404 | |
| DELETE | `/applications/{clientId}` | 204 400 404 502 | |
| POST | `/applications/{clientId}/roles` | 204 400 404 500 502 503 | One call per API |
| POST | `/applications/{clientId}/secret` | 200 400 404 502 503 | The only other response with a secret |
| GET | `/applications/{clientId}/keys/{api}` | 200 400 404 501 502 | Not built: 501 |

**Create grants the roles of the APIs asked for**, and removes the registration again if a grant
fails. `/roles` grants one more API's role to an existing application, one call per API.

**`clientSecret` appears in two responses**, the 201 from create and the 200 from
`/secret`. Entra returns it once and has no call that reads it back, so a lost secret means
regenerating rather than looking it up. A subscription key is the opposite: always recoverable
from APIM, through `/apim/subscription-keys/{name}/values`.

**Regenerating adds the new secret before removing the old**, so a failure at either step leaves
the old one working. Once it succeeds the old secret stops working straight away.

**404, not 403, for someone else's application.** A 403 confirms it exists and belongs to somebody.

## Production requests

| Method | Path | Returns | |
|---|---|---|---|
| POST | `/production-requests` | 201 400 404 409 500 | One per application; 409 on a second |
| GET | `/production-requests` | 200 400 404 | The caller's own, newest first, each naming its application |
| GET | `/production-requests/{reference}` | 200 400 404 | One request in full, the caller's own only |
| DELETE | `/production-requests/{reference}` | 204 400 404 | The application it named is untouched |

**Nothing is issued here.** Client ids, secrets, subscription keys and publisher ids are still
created by hand offline; the Data Access Panel decides. This records what was asked for.

**400, not 404, for a client id that is not yours.** Unknown and someone else's answer the same
way, so the response never says whose an application is. The reference is minted here and keeps
the `AMP-` prefix.

## The API catalogue

| Method | Path | Returns | |
|---|---|---|---|

**No `requestingUserId`** — reference data with nothing of anyone's in it, and the web needs it to
render a picker.

**The short code is the key.** It is the APIM path segment after `amp/`, the bracketed suffix on
every APIM display name, and the last segment of a subscription name. `title`, `catalogueName`,
`productId`, `tryItNowProductId`, `gatewayPath` and `role` all hang off it.

**`productId` is held, not derived.** Stripping `api-` from the catalogue name gives the right
product for only half the catalogue - `slc`, `hrds` and `rcc` all disagree with it, and a wrong
product id is an APIM *Product not found* that surfaces as a 502 about an unreachable upstream.

Seeded with `slc` and `rcc`; the rest go in as each is confirmed against the instance.

## APIM

`requestingUserId` as well. A subscription belongs to whoever created it, and ownership is carried
by the name rather than a row of ours: it starts with the caller's prefix, `amp-user001-`. Listing
shows only their own, and naming someone else's reads as 404 rather than 403 - the instance is
shared with SPS, and a 403 would confirm the subscription exists.

Creating takes a `clientId` and a short code, one API per call so a UI looping over several can
show progress and report the ones that failed. The name is derived as
`amp-userNNN-<appname>-<shortCode>` rather than supplied, which is what keeps it inside the
caller's prefix, and the product comes from the catalogue. Revoking is the same endpoint in
reverse: the subscription goes from APIM and the row claiming the application has it goes too.

| Method | Path | Returns | |
|---|---|---|---|
| GET | `/apim/subscription-keys` | 200 400 404 500 502 | Never key values |
| POST | `/apim/subscription-keys` | 201 400 404 409 500 502 | Subscribes one application to one API |
| GET | `/apim/subscription-keys/{name}/values` | 200 400 404 500 502 | |
| DELETE | `/apim/subscription-keys/{name}` | 204 400 404 500 502 | Takes the `application_api` row with it |

**Subscribing twice answers 409.** Azure's own call is a PUT: it would silently re-point an
existing subscription at a different product and report it as created.

**Delete is deliberately not idempotent.** Azure answers a delete of something absent with success,
which on an instance shared with the SPS team leaves you unable to tell a key you revoked from one
that was never there.

**`/values` is separate from the list** so that reading a key appears in an access log, which it does
not if every list quietly returns secrets.

## What the status codes mean

| | |
|---|---|
| 400 | A field is missing or breaks its rule |
| 404 | Not found, or not yours |
| 409 | The name is taken |
| 500 | **The upstream answered and refused.** A missing role assignment or Graph permission. Not retryable |
| 502 | **The upstream could not be reached.** Retryable; nothing was left half-created |
| 501 | Specified, not built yet |
| 503 | This environment is not configured. Should never reach a real user |

The 500 and 502 distinction is the useful one: 500 means someone needs to grant a permission, 502
means try again.

## Not built yet

- `/apim/products` is not built; without it there is no way to discover a `productId`, which
  creating a subscription key requires.
- `/applications/{clientId}/keys/{api}` is specified and not built; it answers 501. Subscribing writes an
  `application_api` row, so the record of which APIs an application has subscribed to exists, but
  nothing reads it back over the API.
