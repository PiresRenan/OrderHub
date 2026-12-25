# ADR-0026 — Functional Staff roles and a position of their own

Status: ACCEPTED. The status becomes TESTED only with the qualification evidence of the implementation.

Task: OH-031, [Issue #62](https://github.com/PiresRenan/OrderHub/issues/62).

Classification: **v1.0.0 release scope**, admitted by the 2026-09-30 scope amendment recorded in ADR-0020.

## Context

The only role that existed was `INITIAL_TENANT_GOVERNANCE_V1`, and the only position was the governor's, with
every permission and the highest band. Every Staff member was placed in it, so no invitation could give less
than the authority of the first governor.

## Decision

### Roles

Six system roles (`BUILTIN_FUNCTIONAL`, persona `STAFF`, no Tenant, band `OPERATIONAL`), five added by V55 and
`ORDERS_OPERATOR` by V66 (ADR-0032). A role only carries a permission that protects an operation of the contract.

| Role | Permissions |
|---|---|
| `CATALOG_MANAGER` | `CATALOG_VIEW`, `CATALOG_MANAGE`, `CATALOG_PRICE_MANAGE`, `INVENTORY_VIEW` |
| `INVENTORY_OPERATOR` | `CATALOG_VIEW`, `INVENTORY_VIEW`, `INVENTORY_RECEIVE` |
| `INVENTORY_MANAGER` | `CATALOG_VIEW`, `INVENTORY_VIEW`, `INVENTORY_RECEIVE`, `INVENTORY_ADJUST`, `INVENTORY_POLICY_MANAGE`, `ORDERS_VIEW` |
| `OPERATIONS_MANAGER` | `CATALOG_VIEW`, `CATALOG_MANAGE`, `CATALOG_PRICE_MANAGE`, `INVENTORY_VIEW`, `INVENTORY_RECEIVE`, `INVENTORY_ADJUST`, `INVENTORY_POLICY_MANAGE`, `CUSTOMERS_VIEW`, `CUSTOMERS_MANAGE`, `ORDERS_VIEW` |
| `AUDITOR` | `CATALOG_VIEW`, `INVENTORY_VIEW`, `TENANT_MEMBERS_VIEW`, `CUSTOMERS_VIEW`, `ORDERS_VIEW` |
| `ORDERS_OPERATOR` | `CATALOG_VIEW`, `INVENTORY_VIEW`, `CUSTOMERS_VIEW`, `CUSTOMERS_MANAGE`, `ORDERS_VIEW` |

They are assigned through the existing Staff provisioning, within the existing delegation policy: the actor
must be able to delegate the whole role and the whole position, in the same Tenant.

### Position

Every Tenant with the governor position has the department and position `OPERATIONS_V1`, band `OPERATIONAL`,
whose ceiling is the union of the six roles. It has no permission to govern (`TENANT_MEMBERS_MANAGE`,
`TENANT_ROLES_ASSIGN`, `TENANT_PRIVILEGED_ROLES_ASSIGN`). V55 creates it in existing Tenants, and the first-Staff
ceremony creates it, or validates it when it exists, in the same transaction as the governor position.

V66 adds `CUSTOMERS_VIEW`, `CUSTOMERS_MANAGE` and `ORDERS_VIEW` to the ceiling of every existing operations
position, and the two Customer permissions to every governor role and position.

A later permission reaches a role or this ceiling only by a new migration and a change of this table; a test
compares both with the database.

## Compatibility

V55 adds data only; the previous application version may run at the same time. A first-Staff ceremony issued by
that previous version after V55 does not create `OPERATIONS_V1` in its Tenant: run the ceremony with this
version. A Tenant that already has a role of its own with one of the five codes refuses the migration.

## Limitation

No operation changes the role or the position of somebody who already entered. The only way is to terminate
the membership and invite again, and a terminated membership is never reactivated: the same internal User cannot
enter that Tenant again. The person returns only with another identity at the provider, which becomes another
internal User. Choose the role with that in mind.

## Rejected alternatives

- **Roles under the governor position:** the ceiling would still allow governing.
- **Roles per Tenant:** the same vocabulary copied in every Tenant, with nothing that keeps it equal.
