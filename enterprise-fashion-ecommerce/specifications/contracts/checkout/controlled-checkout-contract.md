# Controlled Checkout Contract

Draft v0.1.0, 2026-12-03. The [OpenAPI companion](controlled-checkout.openapi.yaml)
defines the isolated HTTP representation.

## Controlled authority

The project founder supplied the current confirmation recorded on 2026-12-03.

> I confirm 04B-D01–04B-D05 as recommended, including all stated conditions, refinements and deferred operational capabilities.

The same instruction explicitly authorizes these policies.

1. Action-specific authority derives from the controlled Cart fixture and
   binds the exact owner and Cart. Owner isolation, protected browser
   grants, Origin validation and CSRF protection apply.
2. One active attempt uses an immutable non-empty Cart revision. Cart changes
   invalidate progression and require cleanup. A replacement must wait for
   unresolved reservation effects.
3. Checkout presents exact current authoritative ZAR Base Prices and requires
   acknowledgement of that evidence. Evidence changes invalidate the
   acknowledgement. Missing, withdrawn, inconsistent, unproven or
   unavailable Pricing withholds readiness.
4. Deterministic multi-line reservations bind exact Checkout, line, quantity
   and operation identities, qualified fixture location and controlled
   duration. Partial success withholds readiness. Confirmed holds require
   compensation on governed failure or cancellation. Uncertain effects
   require reconciliation with the original operations.
5. Inventory owns current observation and narrow recovery of an existing
   reservation based on the original durable binding and current contextual
   recovery authority. Continued purchase eligibility and location admission
   are unnecessary for observation, reconciliation or release. Recovery
   cannot create, extend, renew, transfer, commit or consume Stock reservations.
6. Current Cart, Product, Pricing, acknowledgement and active reservation
   evidence must agree before reporting readiness. Historical success,
   contradiction, expiry, release, unavailable evidence or unresolved
   effects cannot establish current readiness.

Owner-local transactions, durable evidence, exact operation identities,
security controls and applicable independent reviews remain mandatory.
Synthetic authority and fixture policies remain isolated. The confirmation
does not establish independent concurrence or production activation.
DEC-0013 and operational DEC-0015 remain Proposed.

The test transport requires the server-protected Cart grant, exact Origin and
valid CSRF. It checks the supplied Cart identity against the trusted owner
before delegating a Checkout action. The production JAR contains the
owner-neutral implementation and migration. It has no Checkout HTTP binding,
synthetic authority or fixture duration default.

## Snapshot and acknowledgement

One active attempt per fixture owner and Cart is created from an exact
non-empty Cart revision. Repeating the same initiation identity and revision
returns the original revision-zero `INITIATED` receipt from the immutable
journal. This applies after reservation, expiry, cleanup and reconstruction.
Receipt replay cannot advance observation, reservation or compensation.
A separate `OBSERVE` checks the active attempt or an exact Checkout and
initiation pair. This operation can reconcile pending effects and requires
the protected grant, Origin and CSRF. A replacement conflicts until the
prior attempt has finished cleanup.

Product supplies exact publication and Variant evidence. Pricing supplies
current proven ZAR Base Price and its owner evidence reference. Checkout
presents an opaque acknowledgement identity bound to those observed facts
and the attempt revision. Changed facts replace an unaccepted quote or
invalidate a previously acknowledged attempt. Unproven or unavailable facts
withhold readiness. Prices are exact decimal strings on this wire contract.

The response binds the operation by echoing the action, request revision and
acknowledgement quote when applicable. It carries the exact Cart, Checkout
and initiation identities and the immutable Cart revision. A successful
acknowledgement returns an advanced attempt revision with the acknowledged
quote while reserving or ready. If evidence fails during processing it can
instead report invalidation or pending system recovery. An ambiguous
mutation response requires scoped observation of the original attempt.
The browser keeps that original scope in memory and, when available, in
same-tab session storage for refresh. The stored identifiers are only hints.
The server verifies them against its owner-bound scope and durable record.

`CANCELLED` means explicit customer cancellation with completed cleanup.
`INVALIDATED` means system invalidation with completed cleanup. Reasons
distinguish Cart changes, changed price or Product evidence, lost Product
eligibility, ended holds, unavailable evidence and failed allocation.
`RECOVERY_REQUIRED` preserves the cause while compensation is unresolved.
`RESERVING` withholds readiness while allocation is unresolved.

## Orchestration and compensation

Checkout commits each exact operation identity before sending a reservation
or release command. Inventory owns Stock, reservation effects and trusted
time. Lines are allocated in deterministic Product and Variant order. Failure
or cancellation compensates confirmed holds. Unknown results remain in
the durable attempt and are reconciled using their original identifiers.
No owner transaction spans another owner's call.

The Inventory recovery boundary accepts only an exact original hold binding
and a current action-specific decision. It allows current observation,
historical reconciliation and release using originally recorded authority
context plus current recovery attribution. Continued Product purchase
eligibility and current location admission are unnecessary for this recovery.
Recovery cannot allocate, extend, renew, transfer, consume or commit Stock.

Current readiness requires the Cart revision, Product and Pricing evidence,
acknowledgement and exact active holds to agree upon a fresh check. The result
records observation across owner-local boundaries, with no atomic cross-owner
snapshot. The demo uses a single coordinator instance and a fixed fixture-location scope. V25 keeps its snapshot
and immutable revision history across service reconstruction. Recovery is
driven by explicit requests, with no background Checkout worker.

## Exclusions

The controlled scope supplies no purchase authorization, guarantees, payable
amount, operational Guest or Customer identity, tax, discount, delivery,
Payment, Order, Stock commitment or consumption. The fixture location,
duration and browser authority are isolated from production activation.

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 0.1.0 | 2026-12-03 | Draft | Recorded the controlled Checkout authority, revalidation and recovery contract. |
