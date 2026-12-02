---
title: Internal Controlled Stock Reservation and Available-to-Sell Contract
version: 1.0.0
status: Approved
owner: Inventory
last_updated: 2026-12-02
authoritative: false
---

# Internal Controlled Stock Reservation and Available-to-Sell Contract

## Scope and authority

DEC-0015's controlled disposition governs this isolated operation, subject to applicable
independent review. The existing Stock contract and V22 remain the source of the immutable
on-hand fact. Checkout is the only context that may be attested by the controlled authority.
Cart remains intent. No Checkout, Cart, public HTTP or operational entry point is exposed here.

One explicitly eligible logical Stock Location and current exact Product/Variant evidence
are required. Archived Products cannot reserve or supply positive availability. An
authorized release or historical reconciliation can proceed for an Archived association
when the remaining evidence is valid. Product, location, policy and authorization
observations precede the Inventory transaction and do not establish shared consistency.

## Creation, release and time

The immutable intent includes action, reservation and operation identities, exact resource,
positive whole quantity, Checkout reference and correlation. Authority binds that intent,
its use, and current Product, location and policy evidence. The controlled provider supplies
the duration and provenance. There is no operational default. The trusted clock is sampled
after acquiring the Stock lock. The stored creation timestamp and deadline preserve
microsecond precision. Deadline overflow and invalid durations are rejected.

At or after the deadline a reservation is expired. An authorized release before expiry
appends one attributable terminal effect. A new request against an already released or
expired reservation reports its state without an additional effect. Exact operation replay
returns the historical result without extending time or creating another effect.

Each governed assessment advances a durable monotonic time watermark for its resource.
A time sample behind the watermark cannot authorize allocation, release or a numeric
availability result. When an expiry has been established and committed, reconstruction
cannot reactivate it. The trusted provider must supply reliable time. This mechanism
does not establish time progression when no trusted observation occurred.

## Authoritative availability and ordering

The scoped policy must explicitly attest the fixed-Stock, reservations-only boundary.
Commitments, adjustment and consumption paths are excluded. Safety Stock is inapplicable
within this scope. V22 remains immutable. V23 recognizes only reservation creation and release,
with no commitment or quantity-changing Stock writer. Unknown scope withholds a quantity.

Available-to-Sell is confirmed on-hand less applicable active reservations, counted once.
Positive and zero are explicit. Missing Stock, absent Product, Variant non-association,
ineligible Product or location, unknown obligations, inconsistency and unavailability carry
no quantity. Observation does not allocate Stock or authorize a purchase.

Allocation, release and availability lock the exact V22 Stock row without mutating it,
using writable PostgreSQL READ COMMITTED with subsequent statements under the same
transaction. Independent resources use independent locks. The durable watermark and
operation facts commit together with the effect. The ordering boundary ends at transaction
completion. Product or location evidence may change outside that boundary.

## Audit and reconciliation

Each durable operation row binds the effect and required attribution. A failed insert
rolls back the operation. An independently authorized reconciliation compares the original
intent against the unique committed operation and distinguishes committed, absent, conflicting,
invalid and unavailable evidence. The historical operation does not prove current eligibility.
Operation IDs grant no authority. Never retry a different operation blindly after uncertainty.

## Security and change control

Technical review addresses substituted resource and Checkout context, revoked or ineligible
authority, over-allocation, regression of trusted time, audit omission, duplicated effects
and accidental activation. No credentials are stored. Synthetic authority, location policy
and clock are composed only for tests. Independent concurrence and operational review are
separate. Customer duration, local launch harness, commercial API, Stock movements,
commitments, consumption and production activation are deferred.

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 1.0.0 | 2026-12-02 | Approved | Recorded the founder-authorized isolated reservation and Available-to-Sell scope. |
