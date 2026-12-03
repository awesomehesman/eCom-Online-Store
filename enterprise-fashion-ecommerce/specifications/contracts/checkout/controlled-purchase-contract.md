---
title: Controlled purchase and Order confirmation
version: 0.1.0
status: Draft
owner: Checkout
last_updated: 2026-12-03
authoritative: false
review_cycle: Event-driven
---

# Controlled purchase and Order confirmation

This contract describes the isolated PRODUCT-05 demonstration. The
[authorization evidence](controlled-purchase-authorization-evidence.md)
records 05-D01–05-D05 and the build-tool gate. The
[existing Checkout contract](controlled-checkout-contract.md) governs the
preceding retention, acknowledgement and reservation behavior.

## Transport

The test composition exposes `POST /api/v1/purchase`. It requires the
protected controlled Cart grant, current owner and Cart scope, exact
same-origin validation and CSRF. The normal backend runtime has no purchase
HTTP composition. Content types, bounded request parsing, duplicate-member
rejection, no-store responses and safe correlation follow the controlled
Cart transport.

| Action | Fields in addition to action, cartId and checkoutId | Result |
| --- | --- | --- |
| REVIEW | revision | Exact ZAR amount and fingerprint of the complete current final commercial evidence. |
| SUBMIT | operationId, revision, acknowledgement | An authorized claim and controlled progression, or an explicit unresolved or terminal outcome. |
| OBSERVE | operationId | Recovery and observation of the exact original purchase. No new dispatch follows a missing or uncertain Payment observation. |

The response binds the action, Cart, Checkout, applicable operation,
revision and acknowledgement. It carries either a review or an outcome
with exact two-decimal Money. Only the confirmed outcome includes an
Order reference. The browser preserves the original operation in same-tab
storage for recovery. Clearing or losing that storage does not clear or
replace server-side authority.

## Owner evidence and sequencing

Pricing calculates `CONTROLLED-COMMERCIAL-V1` from authoritative current
ZAR Base Prices, quantities and explicit synthetic delivery eligibility.
Discounts, promotions and vouchers are inapplicable. Fixture tax and
delivery charges are each exactly zero. No rounding is authorized.
A revision change invalidates acknowledgement even if the amount is equal.

Checkout records a claim and effect identities before dispatch and binds
them to the exact Cart and Checkout revisions, commercial evidence and
original reservations. Checkout issues a single-use authorization only after
the exact dispatch marker commits. Recovery observes the original Payment
operation, including when the marker exists and the Payment attempt is absent.
Payment rejects effect-capable execution inside an enclosing transaction and
commits the original attempt and initiation evidence before contacting the
isolated provider. Only successful Payment may lead to Order
creation. Inventory converts each exact active reservation to an Order-bound
commitment within its own locked transaction. An Order-owned transaction
records confirmation after independently observing matching Payment and
commitments. Internal Order creation and progression fields do not denote
published Order lifecycle states.

Recovery retains original effect identities following a timeout, lost
acknowledgement, contradiction, Order failure or partial commitment.
Payment serializes controlled provider evidence against the original attempt.
An identical evidence identity and payload replays without another effect.
A conflicting identity, binding or terminal outcome is recorded as an
immutable reconciliation conflict and withholds further progression. The
original financial transaction and any confirmed Order remain durable.
Inventory recovery observes the original conversion operation before
resuming a reliably absent conversion. An expired or unresolved reservation
withholds confirmation and retains existing commitments.
Replacement remains blocked while a purchase is claimed. No automatic
refund, reversal, cancellation, Cart conversion or commitment release
is authorized. Inventory owns the separately authorized commitment
release capability, and Stock consumption remains deferred.

## Availability and exclusions

DEC-0028 remains Proposed. Provider descriptors describe candidate method
coverage and distinguish wallet brands from processing providers. The
provider entries remain disabled. Only the test composition can authorize
the synthetic provider. No credentials, actual money, live callbacks,
provider SDKs or operational Payment, Guest, Customer or delegated authority
are introduced. PAYMENT-07 remains Planned / Deferred.

## Revision history

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 0.1.0 | 2026-12-03 | Draft | Recorded the isolated commercial, purchase, Payment, commitment and confirmation interfaces for review. |
