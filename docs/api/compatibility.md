# HTTP contract compatibility

This page is the compatibility promise of the OrderHub HTTP API, the document
served at `/v3/api-docs`. The contract is committed as
[`openapi.snapshot.json`](openapi.snapshot.json); how it is produced and
regenerated is described in the [API guide](README.md).

## Policy

- **1.x only adds.** A minor or patch release may add operations, optional
  request fields, response fields and documentation. It does not remove
  or rename an operation, a field or a status code, narrow what a request accepts, make an optional
  request field required or change the type of a field.
- **Response values can grow.** The values that the description of a response
  field lists are the known ones. A client must accept a value it does not know:
  adding one is not a breaking change in 1.x. A request may accept more values.
- **What is closed in a response.** These do not change in 1.x: the list of a
  field that has an `enum`, the range of an integer and a `format`. Seven objects
  gain no field either. Six are the two answers of an issued credential, first
  and repeated, which a client tells apart by their fields:
  `StaffProvisioningIssuanceIssued` and `StaffProvisioningIssuanceReplay`,
  `CustomerLinkIssuanceIssued` and `CustomerLinkIssuanceReplay`,
  `ExternalIdentityLinkIssuanceIssued` and `ExternalIdentityLinkIssuanceReplay`.
  The seventh is `ProductVariantAttribute`, which a request carries too.
- **Text limits are for what a client sends.** The length and the pattern of a
  text belong to a request. A response does not promise them.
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

## Checks

On every change, `OpenApiSnapshotTest` compares the generated document with the
committed copy, so each change to the contract is visible in review. Against a
release, `scripts/check-contract-breaking-changes.sh` runs `oasdiff breaking
--fail-on ERR` between the copy committed at the latest `vMAJOR.MINOR.PATCH`
tag and the candidate document; any breaking change fails the build. Until the
first release tag exists there is nothing to compare with and the check says so.

## For API consumers

Pin the OrderHub commit or release you integrate against, and compare
`info.x-contract-digest` (`sha384:<hex>`, the SHA-384 of the canonical document
without that field) on every update. A different digest means the contract
changed: read the diff of `docs/api/openapi.snapshot.json` before adopting the
new version.
