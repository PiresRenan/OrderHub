# HTTP contract compatibility

This page is the compatibility promise of the OrderHub HTTP API, the document
served at `/v3/api-docs`. The contract is committed as
[`openapi.snapshot.json`](openapi.snapshot.json); how it is produced and
regenerated is described in the [API guide](README.md).

## Policy

- **1.x only adds.** A minor or patch release may add operations, optional
  request fields, response fields, error statuses and documentation. It does not
  remove or rename an operation, a field or a status code, narrow what a request
  accepts, make an optional request field required or change the type of a field.
- **An error status can be new.** A client handles an error status that it does
  not know by its class, `4xx` or `5xx`.
- **Response values can grow.** The values that the description of a response
  field lists are the known ones. A client must accept a value it does not know:
  adding one is not a breaking change in 1.x. A request may accept more values
  too, unless a closed part of a response would then carry them.
- **What a response writes is closed.** Every constraint in the schema or in a
  header of a response stays as it is in 1.x, and the
  [list](#what-is-closed-in-a-response) is below. What neither the schema nor this
  page promises may change.
- **Retirement is announced first.** An operation or field that is going to be
  removed is marked `deprecated` in the contract, and stays available for at
  least one further minor release after the one that marks it.
- **Breaking changes only in a major release.** Removing or changing something
  incompatibly happens in the next major version (2.0.0), after the deprecation
  period above.
- **The numbers are exact.** Prices (`minorUnits`) and stock quantities are
  integers from 0 up to 9007199254740991 (2^53 - 1), the largest integer every
  JSON client reads back exactly; an Inventory adjustment delta is signed within
  the same magnitude. A larger value is rejected with `400`.

## What is closed in a response

The type of a field and the fields that are always present are closed by the rule
above. These are the other constraints that a response writes today.
`OpenApiContractTest` compares this list with the contract in both directions, so
a new constraint needs its line here.

- `enum`: `InventoryPolicyView.policy` and `OrderResponse.allocationOutcome`.
- `minimum` and `maximum`: every integer that declares them.
- `format`: every field and header that declares one.
- `additionalProperties: false`: seven objects gain no field. Six are the two
  answers of an issued credential, first and repeated, which a client tells apart
  by their fields: `StaffProvisioningIssuanceIssued`,
  `StaffProvisioningIssuanceReplay`, `CustomerLinkIssuanceIssued`,
  `CustomerLinkIssuanceReplay`, `ExternalIdentityLinkIssuanceIssued` and
  `ExternalIdentityLinkIssuanceReplay`. The seventh is `ProductVariantAttribute`,
  because a request uses it too.
- `minLength`, `maxLength` and `pattern`: `ProductVariantAttribute.key` and
  `ProductVariantAttribute.value`, for the same reason. No other text of a
  response has a length or a pattern.
- `uniqueItems`: `CatalogProductView.categoryIds`.
- `oneOf`: the answers that issue a credential, of
  `identityIssueStaffProvisioning`, `identityIssueInitialStaffProvisioning`,
  `identityIssueCustomerAccountProof` and `identityIssueExternalLinkProof`.
- `const`: the header `Cache-Control: no-store`, in the answers that declare it.

## Checks

On every change, `OpenApiSnapshotTest` compares the generated document with the
committed copy, so each change to the contract is visible in review. Against a
release, `scripts/check-contract-breaking-changes.sh` runs `oasdiff breaking
--fail-on ERR` between the copy committed at the latest `vMAJOR.MINOR.PATCH` tag
and the candidate document. `scripts/contract-severity-levels.txt` turns into
errors changes that this page forbids and `oasdiff` alone accepts or only warns
about.

The check is a help and not a proof: the policy above decides, and the review of
the committed copy has to stop what the check does not see. Within the same
major version it refuses most breaks: for example, an operation, a field or a
request parameter that is removed, even after it was marked `deprecated`; a
status or a header that is removed; an operation id or a schema that is renamed;
a new success status or media type of a response; a request that needs one more
field or has a narrower limit; and a response body with another type, a new
null, a field that may be absent, a wider range, or without one of the
constraints above.

These are examples of what it does not see. It accepts a header whose constant
changes or whose type is dropped, and a response that gets narrower, such as a
lower maximum or a closed list that loses a value. It only warns about a request
pattern that changes, because the new one may accept more. An operation or a
field that is `deprecated` can be removed when it carries an `x-sunset` date
that has passed, and an operation also when its `x-stability-level` is `alpha`.
A request can need one more field when that field is `readOnly`; the contract
uses none of these three.

It is also not reliable for composition. A break can pass when it is written in
an `allOf`, in an `anyOf`, in a new `oneOf` of a request or as a keyword beside
a `$ref`: a request whose items become a new `oneOf` can need one more field,
for example. A permitted change that is written like that can be refused. Today
the contract composes only with `oneOf`, in the four answers that issue a
credential, so any new composition needs a review of each field.

Until the first release tag exists there is nothing to compare with and the
check says so. After that, a tag that is not in the history of the change fails
the check: `main` then has to return to `pre-release`
([ADR-0003](../adr/ADR-0003-branching-versioning-and-release-governance.md)).

## For API consumers

Pin the OrderHub commit or release you integrate against, and compare
`info.x-contract-digest` (`sha384:<hex>`, the SHA-384 of the canonical document
without that field) on every update. A different digest means the contract
changed: read the diff of `docs/api/openapi.snapshot.json` before adopting the
new version.
