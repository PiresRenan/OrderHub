# ADR-0027 — An optional label for a Staff member

Status: ACCEPTED. The status becomes TESTED only with the qualification evidence of the implementation.

Task: OH-032, [Issue #62](https://github.com/PiresRenan/OrderHub/issues/62).

Classification: **v1.0.0 release scope**, admitted by the 2026-09-30 scope amendment recorded in ADR-0020.

## Context

The Staff reads return identifiers only. Whoever administers a Tenant cannot tell one member, or one open
invitation, from another.

## Decision

The invitation of a Tenant may carry `staffLabel`. The first-Staff ceremony, which the Platform starts, does
not accept it.

### Purpose and necessity

The only purpose is that the Tenant recognises its own members and invitations. It is optional, is never used
to authenticate, authorize, contact or find a person, and nothing depends on it. The person's account,
e-mail address and name at the identity provider are not read.

### Classification and who reads it

It is personal data written by the Tenant about a member. Only the Tenant reads it, through the Staff list and
the open invitations, under `TENANT_MEMBERS_VIEW` or `TENANT_MEMBERS_MANAGE` as those operations require.
The Platform has no operation that returns it. It appears in no log, metric, trace, problem response, evidence
table or analytical table. Database operators and backups contain it.

### Rule

Unicode NFC; 1 to 80 characters; no leading, trailing or doubled space; at most four ASCII digits. The value is
never trimmed or normalized by the service, and a refusal does not repeat it.

- The application accepts only letters, combining marks, the ASCII digits, space and `. , ' ’ ( ) -`.
- The database, even without the application, refuses controls, the other ASCII signs (`@` and `<` among them)
  and invisible and direction characters. It does not hold the positive list, so a direct write can store
  another symbol or an unusual space.

### Retention

| Where | Written | Erased |
|---|---|---|
| Invitation | at issuance | on consumption, on cancellation, or by an hourly batch once expired for more than one hour |
| Staff profile | on consumption | in the transaction that terminates the membership, or by the hourly sweep when that did not happen; suspension keeps it |

The batch takes at most 100 invitations each hour and skips rows that another transaction holds.

The sweep covers a termination that left the label in the profile, as the previous version does. In each run it
reads at most ten pages of 100 labelled profiles in the order of User and Tenant, asks Users for the membership
statuses and erases the labels of the terminated ones; no module reads another's schema. It takes no row lock,
because a terminated membership never becomes active again. It resumes where the previous run stopped and starts
again after the last profile, so up to 1,000 labelled profiles are all seen every hour and more take one more hour
for each further thousand. The position is in memory: a restart starts from the beginning.

Both are on unless `orderhub.workforce.staff-label-purge.enabled=false`;
`orderhub.workforce.staff-label-purge.fixed-delay` changes the interval. Backups keep the value until they
expire.

### Replay

An invitation with a label has a fingerprint of its own domain (`…:v2`) that includes the label, so repeating an
operation with another label is a conflict. Without a label the fingerprint is the earlier one, byte for byte.

## Legal assessment

Before launch, the controller of the data assesses this processing under the LGPD (legal basis, information to
the person, requests of the person). This record does not replace that assessment.

## Compatibility

V56 adds two nullable columns and V57 validates their checks. The previous application version may run at the
same time: it writes no label and does not return one, and a termination it executes leaves the label in the
profile until the hourly sweep of this version erases it.

## Rejected alternatives

- **Reading the name from the identity provider:** more data than the purpose needs, from another controller.
- **Free text:** would become a place for documents, telephone numbers and addresses.
