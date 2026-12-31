# Error codes

Every error response of an operation of the contract is a Problem Details document (`application/problem+json`,
RFC 9457). Its `type` is `urn:orderhub:problem:<type>`. `type` and `code` are both stable and neither can be derived
from the other: the tables list each pair. A client can branch on `code` and never on `detail`, which is free text and
may change. A test compares this page with the code, so a code that is added or removed without this page fails the
build.

A request that reaches no operation is different. An unknown route gets a `404` without `type` and `code`. Some refusals
are no Problem Details document at all. For example, a path that the HTTP server itself refuses, such as one with an
encoded slash or with bytes that are not text, gets a `400` in HTML, and a browser origin that is not admitted gets a
`403` in plain text.

## Failures a client can repeat

| Code | Type | Status | Meaning |
| --- | --- | --- | --- |
| `TEMPORARILY_UNAVAILABLE` | `temporarily-unavailable` | 503 | The database was busy or lost: a full connection pool, a lock wait or a transaction that ran out of time, a deadlock, a serialization failure. Nothing was written, so every route can be repeated after `Retry-After: 1`. When the connection was lost and it is not known whether the transaction committed, the same answer is given only on `POST /orders`, which is safe to repeat with the same `Idempotency-Key`. |
| `authentication-unavailable` | `authentication-unavailable` | 503 | The token could not be verified for the moment. `Retry-After` is `5` when no public key of the issuer is held, and `1` when the database failed for a moment while the identity was looked up. |

## Orders

| Code | Type | Status | Meaning |
| --- | --- | --- | --- |
| `IDEMPOTENCY_KEY_INVALID` | `idempotency-key-invalid` | 400 | The `Idempotency-Key` header is missing or malformed. |
| `IDEMPOTENCY_KEY_REUSED` | `idempotency-key-reused` | 422 | The key was used with different request content. |
| `IDEMPOTENCY_REQUEST_IN_PROGRESS` | `idempotency-request-in-progress` | 409 | The first request of this key is still running. Repeat later with the same key. |
| `CUSTOMER_ORDER_ACCESS_DENIED` | `customer-order-access-denied` | 403 | The caller cannot act on Orders of this Tenant. |
| `ORDER_NOT_FOUND` | `order-not-found` | 404 | The Order does not exist for this caller. |
| `REQUEST_TOO_LARGE` | `request-too-large` | 413 | The body is above the size limit (any operation with a body), or an Order has too many lines. |
| `ORDER_NOT_ACCEPTED` | `order-not-accepted` | 409 | A variant cannot be ordered. |
| `INVENTORY_COMMITMENT_REJECTED` | `inventory-commitment-rejected` | 409 | Stock cannot cover the quantity under the Tenant policy. |
| `PRICE_UNAVAILABLE` | `price-unavailable` | 409 | A variant of a priced Order has no price in the currency. Nothing is stored. |
| `ORDER_TOTAL_TOO_LARGE` | `order-total-too-large` | 422 | The total is above 9007199254740991. Nothing is stored. |
| `ORDER_TOTAL_CHANGED` | `order-total-changed` | 409 | The current total is not the expected one. Nothing is stored. |
| `INTERNAL_ERROR` | `internal-error` | 500 | A technical failure that is not known to be repeatable. |
| `REQUEST_VALIDATION_FAILED` | `validation` | 400 | A field failed validation; the response lists the constraint codes. |
| `MALFORMED_REQUEST` | `malformed-request` | 400 | The body is not valid JSON of the expected shape. |
| `TYPE_MISMATCH` | `type-mismatch` | 400 | A parameter has the wrong type. |
| `REQUEST_BINDING_FAILED` | `request-binding` | 400 | A parameter or header could not be bound. |
| `UNSUPPORTED_MEDIA_TYPE` | `unsupported-media-type` | 415 | The content type is not accepted. |
| `NOT_ACCEPTABLE` | `not-acceptable` | 406 | The response type asked for is not offered. |
| `METHOD_NOT_ALLOWED` | `method-not-allowed` | 405 | The method is not allowed for the route. |

## Storefront

| Code | Type | Status | Meaning |
| --- | --- | --- | --- |
| `CUSTOMER_CATALOG_ACCESS_DENIED` | `customer-catalog-access-denied` | 403 | The caller may not read the catalog of this Customer: an absent Customer and a Customer of someone else are the same answer. |

An invalid page size or currency is `REQUEST_VALIDATION_FAILED`.

## Authentication and access

| Code | Type | Status | Meaning |
| --- | --- | --- | --- |
| `authentication-required` | `authentication-required` | 401 | A valid bearer token is required. |
| `bootstrap-authentication-required` | `bootstrap-authentication-required` | 401 | The same, for the two `/identity/bootstrap/*` routes. |
| `authentication-failed` | `authentication-failed` | 500 | Identity verification failed for a technical reason. |
| `access-denied` | `access-denied` | 403 | The caller lacks the permission. |

## Administration, identity, catalog, inventory and discovery

A Category hierarchy has at most 10 levels, the root counting as level one. Creating a Category or changing its parent
beyond that answers `CATEGORY_DEPTH_EXCEEDED`; changing a parent counts the height of the subtree that moves.

Each module answers with its own codes. A `*-request-rejected` code carries the status of the framework error (for
example 405, 406 or 415).

| Code | Type | Status |
| --- | --- | --- |
| `administration-access-denied` | `administration-access-denied` | 403 |
| `administrative-target-not-found` | `administrative-target-not-found` | 404 |
| `organization-unavailable` | `organization-unavailable` | 404 |
| `administrative-state-conflict` | `administrative-state-conflict` | 409 |
| `invalid-administration-request` | `invalid-administration-request` | 400 |
| `administration-request-rejected` | `administration-request-rejected` | framework |
| `administration-technical-failure` | `administration-technical-failure` | 500 |
| `identity-lifecycle-unavailable` | `identity-lifecycle-unavailable` | 403 |
| `identity-lifecycle-conflict` | `identity-lifecycle-conflict` | 409 |
| `invalid-identity-lifecycle-request` | `invalid-identity-lifecycle-request` | 400 |
| `identity-lifecycle-request-rejected` | `identity-lifecycle-request-rejected` | framework |
| `identity-lifecycle-technical-failure` | `identity-lifecycle-technical-failure` | 500 |
| `order-not-found` | `order-not-found` | 404 |
| `customer-not-found` | `customer-not-found` | 404 |
| `customer-reference-in-use` | `customer-reference-in-use` | 409 |
| `CATEGORY_DEPTH_EXCEEDED` | `category-depth-exceeded` | 409 |
| `catalog-access-denied` | `catalog-access-denied` | 403 |
| `catalog-authentication-required` | `catalog-authentication-required` | 401 |
| `catalog-target-not-found` | `catalog-target-not-found` | 404 |
| `catalog-state-conflict` | `catalog-state-conflict` | 409 |
| `invalid-catalog-request` | `invalid-catalog-request` | 400 |
| `catalog-request-rejected` | `catalog-request-rejected` | framework |
| `catalog-technical-failure` | `catalog-technical-failure` | 500 |
| `inventory-access-denied` | `inventory-access-denied` | 403 |
| `inventory-target-unavailable` | `inventory-target-unavailable` | 404 |
| `inventory-conflict` | `inventory-conflict` | 409 |
| `inventory-quantity-conflict` | `inventory-quantity-conflict` | 409 |
| `inventory-technical` | `inventory-technical` | 500 |
| `inventory-request-rejected` | `inventory-request-rejected` | 400 or framework |
| `inventory-technical-failure` | `inventory-technical-failure` | 500 |
| `invalid-tenant-discovery-request` | `invalid-tenant-discovery-request` | 400 |
| `tenant-discovery-request-rejected` | `tenant-discovery-request-rejected` | framework |
| `tenant-discovery-technical-failure` | `tenant-discovery-technical-failure` | 500 |
