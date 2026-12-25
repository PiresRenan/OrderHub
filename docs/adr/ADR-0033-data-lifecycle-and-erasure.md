# ADR-0033 — Data terms, purge of one-time proofs and erasure of a person

Status: IMPLEMENTED — the terms are proposals until the owner of the installation confirms them.

Task: OH-047, [Issue #81](https://github.com/PiresRenan/OrderHub/issues/81).

## Context

One-time proofs are never removed, analytical retention is off, and there is no way to remove the sign-in identity of
a person. The [data retention list](../operations/data-retention.md) states what each table holds.

## Decisions

1. **Terms (all `PROPOSED`).** One-time proofs: 30 days after expiry. Analytical facts: 12 months. Analytical
   pseudonyms and the issuer and subject pair: until the person is erased. Evidence: 5 years after the Tenant leaves;
   no mechanism enforces this yet, because no Tenant can leave yet. Order idempotency records have no term
   ([ADR-0010](ADR-0010-durable-order-request-idempotency-and-recovery.md)); their size is watched.
2. **Purge of proofs.** `users`, `customers` and `workforce` each purge their own table every hour, in bounded
   batches with `FOR UPDATE SKIP LOCKED`, with a limit per pass. The purge is on by default. The database refuses, for
   every account, to delete a proof that has not been expired for 24 hours. The application account gets `DELETE` on
   these three tables only. **Once a proof is purged, a retry with its `operationId` is no longer recognised as a
   retry:** it is a new request.
3. **Analytical purge.** The existing purge is switched on in the Kubernetes base with an explicit window. The
   packaged configuration keeps it off and still fails at start if it is switched on without a window.
4. **Erasing a person** is a one-shot command of the same image, `erase-person`, run with the migration account. It
   refuses while the person has a membership that has not ended or any administrative grant; those end first through
   the normal operations, which have their own rules (for example, the last governor of a Tenant). In one transaction
   it replaces issuer and subject by `urn:orderhub:erased` and the binding identifier, makes the bindings inactive,
   cancels the pending identity link proofs of the person, removes the analytical pseudonyms and any Staff label, and
   records one `ERASED` evidence with internal identifiers only, in
   `users.person_erasure_events`, a table the application account cannot read or write. A pending proof is cancelled, not deleted, because of
   the 24 hour rule; the purge removes it later. The database accepts this one change of a binding and never the way
   back, and the application account may only change whether a binding is active.
5. **Evidence stays.** It holds internal identifiers that no longer lead to anyone, and it is the reason the records
   can still be audited.
6. **Restoring a backup brings the person back.** Keep the receipts, and after a restore run the command again with
   the `userId` of every receipt issued after the restored instant, before opening traffic.

## Limits

- The first-operator ceremony keeps a digest that covers issuer and subject. It is not removed.
- Analytical facts lose their pseudonym mapping. Their source event identifier still matches the workforce evidence,
  which names the internal `userId`.
- A projection still outstanding when a person is erased would create a new pseudonym for that `userId`.
