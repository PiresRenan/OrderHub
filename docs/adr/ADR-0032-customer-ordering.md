# ADR-0032 — Customer ordering from end to end

Status: IMPLEMENTED — "Delivery" below says where each part is proved.

Task: OH-046, [Issue #80](https://github.com/PiresRenan/OrderHub/issues/80).

## Context

A Customer can link an account, create an Order and read one Order by its
identifier. Nothing else of the journey exists over HTTP: no operation creates a
Customer profile, a Customer cannot see what may be ordered or list past Orders,
and the company cannot see the Orders it received. An Order also stores neither a
price nor a date, so a price change after the purchase leaves no answer to what
was agreed.

The goal is one journey with no manual database writes: a Staff member creates
the Customer, the Customer links an account, sees what may be ordered with price
and availability, orders and reads its Orders; the company reads what it
received.

## Decisions

1. **Customer creation.** `PUT /administration/tenants/{tenantId}/customers/{customerId}`
   with a caller-chosen UUID version 4 or 7, with the semantics of
   [ADR-0024](ADR-0024-administrative-read-model-and-retry-safe-creation.md):
   `201` when created, `200` when identical, `409` when different, and a
   `Location` that can be read. The body is `reference`, the company's own code
   for the Customer (`[A-Za-z0-9][A-Za-z0-9._-]{0,63}`), unique per Tenant.
   There is no name, contact or document: 1.0.0 stores no personal data of the
   Customer, and the API documentation says the reference must not hold any.
2. **Staff reads.** `GET …/customers/{customerId}` and
   `GET …/customers?limit&afterId` return the reference, the creation date and
   whether an account is linked. Without them nobody can find a Customer to issue
   the link proof.
3. **Permissions.** `CUSTOMERS_VIEW` and `CUSTOMERS_MANAGE` for Staff and
   `CUSTOMER_CATALOG_VIEW` for the CUSTOMER persona. Issuing and cancelling a
   link proof accepts `CUSTOMERS_MANAGE` or, as today, `TENANT_MEMBERS_MANAGE`,
   so that serving Customers no longer needs authority over Staff and nobody loses
   access. One migration grants the two Staff permissions to the governance role
   and position of each Tenant, to the ceiling of the `OPERATIONS_V1` position
   and to these roles: `OPERATIONS_MANAGER` (view and manage Customers, view
   Orders), `INVENTORY_MANAGER` (view Orders), `AUDITOR` (view Customers and
   Orders). It also creates `ORDERS_OPERATOR` (view Catalog and Inventory, view
   and manage Customers, view Orders).
4. **Evidence.** A new insert-only table, `customers.customer_profile_events`,
   written once in the same transaction. `account_link_events` is not widened:
   its constraints are worth more than a saved table.
5. **The Customer finds itself.** `GET /storefront/customer-accounts` returns the
   Customer accounts linked to the caller in the Tenant (identifier and
   reference, at most 100).
6. **Customer catalog.** A new `storefront` module composes Catalog, Inventory
   and account links through public ports. It cannot live in Catalog, which
   Inventory already depends on, nor in Orders, because it writes nothing.
   `GET /storefront/variants?customerId&currency&limit&afterId` returns active
   Variants of active Products that have a price in that currency: identifier,
   Product, SKU, names, price and `available`. The exact account link authorizes
   it, with the same `403` for an absent and a foreign Customer. The page is
   bounded by what is examined
   ([ADR-0021](ADR-0021-self-scoped-tenant-discovery.md)), with `nextAfterId`, and
   a partial index covers the active rows.
7. **Availability.** One batched Inventory read, one statement, with the rule an
   Order of one unit meets: `DENY` needs `on_hand - committed - safety_stock >= 1`,
   `ALLOW_BACKORDER` needs a position, and without a policy it is false. It is a
   hint, not a reservation, and the documentation says so. A page of 100 costs a
   fixed number of statements, counted by a test.
8. **Frozen price.** `POST /orders` accepts `currencyCode` and
   `expectedTotalMinorUnits`, both or neither. With them, the Order reads the base
   prices in its own transaction, stores the unit price of each line and the total
   on the header, and refuses, after the existing Catalog refusal and in this
   order: `409` `PRICE_UNAVAILABLE` when a Variant has no price; `422`
   `ORDER_TOTAL_TOO_LARGE` above 9007199254740991; `409` `ORDER_TOTAL_CHANGED`
   when the total differs from the expected one. Inventory comes last, so the lock
   order (Catalog, then Inventory) does not change. Arithmetic is exact and error
   bodies carry no price or identifier. Without the two fields the Order is born
   without a price, as today; a first-party client is expected to send them. With
   them the idempotency fingerprint uses another operation name in its canonical
   bytes; without them it is byte for byte what it was. A replay returns what was
   stored, whatever the price is now. A refusal leaves no record, so the same key
   can be used again.
9. **Date and Customer list.** `orders.orders` gains `created_at`, with a stable
   default that does not rewrite the table. Orders written before that migration
   carry the time of the migration: no published release wrote any.
   `GET /orders?customerId&limit&beforeId` returns the Orders of that Customer,
   newest first, 1 to 100 per page (50 by default): identifier, status, date,
   currency and total. It needs `CUSTOMER_ORDERS_VIEW` and the exact account
   link; an absent and a foreign Customer give the same `403`. A `beforeId` that
   is not an Order of that Customer gives an empty page with no cursor. Index
   `(tenant_id, customer_id, created_at DESC, id DESC)`.
10. **The company reads what it received.**
    `GET /administration/tenants/{tenantId}/orders?limit&beforeId` and
    `GET …/orders/{orderId}` need `ORDERS_VIEW`, checked before any read, and
    give the same shape and order as the Customer list plus `customerId`. Every
    refusal is the `403` of the other reads of that path; an Order that does not
    exist in the Tenant is `404`, for permission holders only. Index
    `(tenant_id, created_at DESC, id DESC)`. Read only: changing the state of an
    Order stays out.
11. **Out of 1.0.0.** Price rules, taxes, discounts, promotions, shipping costs,
    payment, cancellation by the Customer, picking and dispatch, text search,
    unlinking a linked account and public self-registration.

## Operations

| Operation | Route | Authority |
| --- | --- | --- |
| `identityEstablishCustomer` | `PUT /administration/tenants/{tenantId}/customers/{customerId}` | `CUSTOMERS_MANAGE` |
| `identityViewCustomer` | `GET /administration/tenants/{tenantId}/customers/{customerId}` | `CUSTOMERS_VIEW` |
| `identityListCustomers` | `GET /administration/tenants/{tenantId}/customers` | `CUSTOMERS_VIEW` |
| `storefrontCustomerAccounts` | `GET /storefront/customer-accounts` | account link |
| `storefrontVariants` | `GET /storefront/variants` | `CUSTOMER_CATALOG_VIEW` and the exact link |
| `ordersList` | `GET /orders` | `CUSTOMER_ORDERS_VIEW` and the exact link |
| `ordersListReceived` | `GET /administration/tenants/{tenantId}/orders` | `ORDERS_VIEW` |
| `ordersViewReceived` | `GET /administration/tenants/{tenantId}/orders/{orderId}` | `ORDERS_VIEW` |

## Anticipated breakage

| Breakage | Containment |
| --- | --- |
| The previous version inserts a Customer without `reference` during the switch | no route inserts one today; existing rows are filled before `NOT NULL` |
| The previous version inserts an Order without the new columns | the columns are nullable or have a default; a test runs the old insert |
| Two identical creations at once | primary key and unique index decide; a lock-wait test proves one `201`, one `200` and one evidence row |
| The reference belongs to another Customer | `409` with its own code, only for `CUSTOMERS_MANAGE` |
| The total exceeds the safe JSON integer | `422` before anything is stored; tested at the limit and one above |
| The price changes between the list and the Order | `409`, nothing stored and the idempotency key still free |
| `available` is true and the Order is refused | the existing stock `409` stands and the client reads the list again |
| A large Catalog with almost no prices | the bound on what is examined |
| Fixed counts of operations, permissions, tables and schema version | raised by the commit that changes them |

## Migrations

Forward-only, starting at V58. New columns accept the previous application
version during the switch. Indexes are built with `CONCURRENTLY`, one per file.
`afterMigrate.sql` carries the privileges: the application inserts profiles and
evidence and never changes them.

## Delivery

The decisions arrived in separate commits.

- Price and date on the Order (decisions 8 and the date of 9): done, V58 and V59,
  proved by `SeededOrderPricingE2ETest`.
  The price is read without a lock inside the Order transaction, before the Order
  is written, because the application account may only insert Orders.
- Order lists (decisions 9 and 10): done, V60 and V61, proved by
  `SeededOrderListsE2ETest` and `PostgreSqlOrderListingPlanTest`; measures below.
- Customer creation, reads, permissions and evidence (decisions 1 to 4): done,
  V62 to V66. Beyond the decisions: a read of an absent Customer answers 404
  `customer-not-found` to a permission holder; a list filtered by `reference`
  refuses a cursor; a page of Customers costs 10 statements for one row and for a
  hundred (authentication included).
- Customer accounts, catalog and availability (decisions 5 to 7): done, V67 and
  V68, in the `storefront` module; measures below. Proved by
  `SeededStorefrontE2ETest`, `PostgreSqlStorefrontCatalogPlanTest` and
  `PostgreSqlUnitAvailabilityPlanTest`.
- The whole journey through the API, without a manual write: done, proved by
  `SeededCustomerJourneyE2ETest`.

## Measures of the Order lists

Statements per request, the same for one row and for a hundred (authentication
included): `ordersList` 5, `ordersListReceived` 10, `ordersViewReceived` 11.
Creating an Order costs one statement more with a price than without, whatever
the number of lines (16 and 17 for one line, 19 and 20 for two).

`EXPLAIN (ANALYZE, BUFFERS)` of the four page statements over 100 000 synthetic
Orders of one Tenant, half of them of one Customer, three to each date, on
PostgreSQL 18.6, 51 rows asked. Times come from a shared development machine;
the plans and buffers are the evidence.

| Page | Plan | Shared buffers | Execution time |
| --- | --- | ---: | ---: |
| Customer, first | index scan on `ix_orders_tenant_customer_created` | 5 | 0.069 ms |
| Customer, middle | primary key for the cursor, then the same index | 11 | 0.151 ms |
| Tenant, first | index scan on `ix_orders_tenant_created` | 5 | 0.061 ms |
| Tenant, middle | primary key for the cursor, then the same index | 11 | 0.173 ms |

No plan sorts, and the cursor is part of the index condition.

## Measures of the Customer catalog

A page of `storefrontVariants` costs four statements of its own (account link,
window of Variants, prices, availability), 7 with authentication, for one Variant
and for a hundred; `storefrontCustomerAccounts` costs one of its own. No
statement takes a lock.

`EXPLAIN (ANALYZE, BUFFERS)` on PostgreSQL 18.6, shared development machine, 101
rows asked from 10 000 ACTIVE Variants (and 2 000 INACTIVE) of one Tenant, and
100 Variants asked at once for prices and availability.

| Statement | Plan | Execution time |
| --- | --- | ---: |
| Window, first and middle | index scan on `ix_catalog_product_variants_active`, Product by primary key | 0.8 to 1.2 ms |
| Prices, one price in the table | sequential scan of the single row | 0.07 ms |
| Prices, every Variant priced | bitmap scan on `pk_catalog_variant_base_prices` | 0.4 to 0.5 ms |
| Availability, 10 000 positions | bitmap scan on `pk_inventory_positions` | 0.3 ms |

No plan sorts.
