# Data retention

One row per table of the database. Terms marked `PROPOSED` are proposals that the owner of the installation has
not yet confirmed. See [ADR-0033](../adr/ADR-0033-data-lifecycle-and-erasure.md). A test compares this list with
the migrated database, in both directions.

"Personal data: yes" includes internal identifiers that point to a person while the person's sign-in identity
exists. After `erase-person` they no longer lead to anyone.

| Table | Personal data | Columns | Purpose | Term | Mechanism | State |
|---|---|---|---|---|---|---|
| `access_control.administrative_grant_audit_events` | yes | actor_user_id, target_user_id | evidence of grant changes | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `access_control.administrative_grants` | yes | user_id | Platform, Organization and Tenant grants | until revoked | revocation | in force |
| `access_control.permissions` | no | - | permission vocabulary | life of the record | normal operations | in force |
| `access_control.role_assignments` | yes | user_id | Staff role assignments | until the person is erased (PROPOSED) | none; the identifier unlinks on erasure | in force |
| `access_control.role_code_registry` | no | - | role code vocabulary | life of the record | normal operations | in force |
| `access_control.role_definitions` | no | - | role definitions | life of the record | normal operations | in force |
| `access_control.role_permissions` | no | - | permissions of a role | life of the record | normal operations | in force |
| `access_control.staff_provisioning_role_events` | yes | actor_user_id, target_user_id | evidence of roles given at provisioning | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `access_control.user_permission_overrides` | yes | user_id | permission exceptions | until the person is erased (PROPOSED) | none; the identifier unlinks on erasure | in force |
| `analytics.subject_pseudonyms` | yes | operational_subject_id | pseudonyms of the analytical facts | until the person is erased (PROPOSED) | erase-person | in force |
| `analytics.workforce_authority_change_facts` | yes | actor_subject_key, affected_subject_key | operational analytics | 12 months (PROPOSED) | hourly purge, switched on in the Kubernetes base | in force |
| `bootstrap.first_operator_ceremony` | yes | operator_user_id, request_fingerprint (digest that covers issuer and subject) | one-shot first operator | life of the installation (PROPOSED) | none | in force |
| `bootstrap.first_operator_ceremony_events` | yes | operator_user_id | evidence of the ceremony | life of the installation (PROPOSED) | none | in force |
| `catalog.administrative_audit_events` | yes | actor_id | evidence of catalog changes | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `catalog.categories` | no | - | categories | life of the record | normal operations | in force |
| `catalog.category_hierarchy_guards` | no | - | concurrency guard | life of the record | normal operations | in force |
| `catalog.media` | no | - | product media | life of the record | normal operations | in force |
| `catalog.product_categories` | no | - | product categories | life of the record | normal operations | in force |
| `catalog.product_variant_attributes` | no | - | variant attributes | life of the record | normal operations | in force |
| `catalog.product_variants` | no | - | variants | life of the record | normal operations | in force |
| `catalog.products` | no | - | products | life of the record | normal operations | in force |
| `catalog.variant_base_prices` | no | - | prices | life of the record | normal operations | in force |
| `customers.account_link_events` | yes | actor_user_id, subject_user_id | evidence of account links | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `customers.account_link_proofs` | yes | issued_by_user_id, credential_digest | one-time account link credential | 30 days after expiry (PROPOSED) | hourly purge | in force |
| `customers.customer_account_bindings` | yes | user_id | link between a User and a Customer | until the person is erased (PROPOSED) | none; the identifier unlinks on erasure | in force |
| `customers.customer_profile_events` | yes | actor_user_id | evidence of Customer creation | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `customers.customer_profiles` | no | reference (a company code; must not hold personal data) | Customers of a Tenant | life of the record | normal operations | in force |
| `inventory.inventory_commitments` | no | - | stock committed to Orders | life of the record | normal operations | in force |
| `inventory.inventory_positions` | no | - | stock positions | life of the record | normal operations | in force |
| `inventory.movements` | yes | actor_user_id | evidence of stock movements | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `inventory.policy_changes` | yes | actor_user_id | evidence of stock policy changes | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `inventory.tenant_policies` | no | - | stock policy of a Tenant | life of the record | normal operations | in force |
| `orders.order_items` | no | - | lines of an Order | life of the record | normal operations | in force |
| `orders.order_request_idempotency` | no | - | retry identity of an Order request | no term (ADR-0010); watch the size | none | in force |
| `orders.orders` | yes | customer_id | Orders received | no term set (PROPOSED) | none | in force |
| `organizations.administrative_audit_events` | yes | actor_user_id | evidence of Organization changes | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `organizations.organizations` | no | - | Organizations | life of the record | normal operations | in force |
| `organizations.tenant_placements` | no | - | Tenants of an Organization | life of the record | normal operations | in force |
| `public.event_publication` | yes | serialized_event (identifiers) | delivery of domain events | until the event is handled | deleted on completion | in force |
| `public.flyway_schema_history` | no | - | applied migrations | life of the record | normal operations | in force |
| `tenants.administrative_audit_events` | yes | actor_user_id | evidence of Tenant changes | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `tenants.tenants` | no | - | Tenants | life of the record | normal operations | in force |
| `users.external_identity_bindings` | yes | issuer, subject, user_id | sign-in identity of a User | until the person is erased (PROPOSED) | erase-person replaces issuer and subject | in force |
| `users.external_identity_events` | yes | user_id | evidence of identity changes | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `users.external_identity_link_proofs` | yes | user_id, credential_digest | one-time identity link credential | 30 days after expiry (PROPOSED) | hourly purge | in force |
| `users.person_erasure_events` | yes | user_id | evidence of an erasure | while backups taken before it can be restored (PROPOSED) | none | in force |
| `users.tenant_membership_events` | yes | actor_user_id, subject_user_id | evidence of membership changes | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `users.tenant_memberships` | yes | user_id | membership of a User in a Tenant | until the person is erased (PROPOSED) | none; the identifier unlinks on erasure | in force |
| `users.users` | yes | id | internal identifier of a person | kept | none; holds nothing but the identifier | in force |
| `workforce.audit_events` | yes | actor_staff_id, affected_staff_id | evidence of authority changes | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `workforce.departments` | no | - | departments | life of the record | normal operations | in force |
| `workforce.job_position_permissions` | no | - | permissions of a position | life of the record | normal operations | in force |
| `workforce.job_positions` | no | - | job positions | life of the record | normal operations | in force |
| `workforce.provisioning_events` | yes | actor_user_id, subject_user_id, staff_id | evidence of Staff provisioning | 5 years after the Tenant leaves (PROPOSED) | none yet; identifiers unlink on erasure | term not enforced |
| `workforce.reporting_relationships` | yes | supervisor_staff_id, subordinate_staff_id | reporting lines | until the person is erased (PROPOSED) | none; the identifier unlinks on erasure | in force |
| `workforce.staff_placements` | yes | staff_id | placement of a Staff member | until the person is erased (PROPOSED) | none; the identifier unlinks on erasure | in force |
| `workforce.staff_profiles` | yes | user_id, staff_label | Staff profile | label until the membership ends | label purge (ADR-0027), erase-person | in force |
| `workforce.staff_provisioning_intents` | yes | issued_by_user_id, secret_digest, staff_label | one-time Staff invitation | 30 days after expiry (PROPOSED) | hourly purge; label purge (ADR-0027) | in force |
