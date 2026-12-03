---
title: Controlled PRODUCT-05 Purchase Authorization Evidence
version: 0.1.2
status: Draft
owner: Checkout
last_updated: 2026-12-03
authoritative: false
review_cycle: Event-driven
---

# Controlled PRODUCT-05 Purchase Authorization Evidence

## Founder disposition

On 2026-12-03 the project founder supplied the following confirmation in
the project conversation.

> I confirm 05-D01–05-D04 as recommended, including the stated conditions, refinements, recovery restrictions and deferred operational capabilities.

This record captures the attributable internal disposition. Mandatory
independent review, owner authority, governed dependency admission and
production artifact isolation apply throughout.

| Decision | Authorized controlled boundary |
| --- | --- |
| 05-D01 | An action-specific Checkout-owned purchase claim binds the exact controlled owner, Cart, Checkout, current revisions, immutable lines, acknowledged final commercial evidence and current active reservations. Durable operation identity prevents duplicate effects and replacement while effects are unresolved. Retain Cart intent. |
| 05-D02 | A versioned synthetic calculation uses exact authoritative ZAR Base Prices, governed quantities and exact line amounts. Discounts, promotions and vouchers are inapplicable. Synthetic tax and delivery charges are explicitly zero for the fixture. Require synthetic delivery eligibility, exact two-decimal ZAR Payment amounts, rejection of unsupported precision and acknowledgement of the complete evidence revision. |
| 05-D03 | Durable purchase authority precedes Payment execution. Validated Payment success precedes Order creation. Exact Order-bound Inventory commitment and independent Order-owned confirmation evidence precede confirmation. Inventory atomically replaces each active hold with its outstanding commitment without double subtraction or increased availability. A separately authorized release operates within Inventory. Adjustment and consumption are excluded. |
| 05-D04 | An isolated server-side deterministic synthetic adapter may exercise correlated, durable Payment effects and success, decline, failure, pending, uncertainty, duplicate and contradictory outcomes. Persist original operation identities before cross-owner effects. Reconcile before retry. Successful Payment followed by Order or Inventory failure preserves purchase and Payment evidence, withholds confirmation and blocks replacement. No automatic Payment, refund, reversal, cancellation or unauthorized commitment release follows. |

PRODUCT-05A may exercise the Order and Inventory foundations with
explicitly authorized isolated test evidence. PRODUCT-05B establishes the
complete controlled Payment-led journey. Both use owner-local transactions,
approved Order lifecycle semantics and isolated activation. Operational
Guest and Customer ownership, tax, discounts, promotions, vouchers,
delivery, Payment authorization/capture, refunds, reversals, customer Order
cancellation, Cart conversion, Stock consumption, fulfilment and production
activation remain deferred.

## 05-D05 Provider readiness direction

Use provider-neutral Payment contracts, extensible method and provider
identifiers, capability classification and an explicit provider-resolution
boundary. Disabled descriptors must remain unavailable for execution and
hidden from the operational storefront. Keep method categories, wallet
brands and processing providers independently identifiable.

Future method categories are Instant EFT / Pay by Bank, credit and debit
cards, digital wallets, Buy Now, Pay Later, and Scan to Pay / QR Code
Payments. The founder's candidate list is Ozow, Payfast, Peach Payments,
Yoco, Apple Pay, Google Pay, Samsung Pay, Payflex, Mobicred, SnapScan and
Zapper. Listing a candidate establishes no supported capability, merchant
approval, commercial agreement or selection. Verify mappings, protocols,
fees and settlement from official provider documentation and merchant
agreements before operational reliance.

Merchant onboarding, documentation, exact dependency admission, Security
review, sandbox validation and activation requirements precede external
execution. Provider-specific adapters, SDKs, credentials, live notification
endpoints, card data and actual financial effects are outside this scope.
The synthetic adapter remains isolated from normal runtime activation.
Future providers must preserve exact amounts, Payment ownership, operation
identity, idempotency, reconciliation, audit and Order confirmation rules.
[DEC-0028](../../decisions/DEC-0028-initial-payment-methods-provider-policy.md)
remains Proposed.

## Engineering baseline gate

At PRODUCT-05 baseline `dc68b11cfcfa45fae1c71b6c5c19b345624cd24f`,
the Wrapper resolves Gradle 8.14.8. [PR #331](https://github.com/awesomehesman/eCom-Online-Store/pull/331)
introduced it through merge `c0954d4`. The dependency review and baseline
validation checks passed. The inspected PR has no submitted reviews, review
threads or issue comments recording an exact-version disposition.

The committed distribution SHA-256 pin
`94da89692fc3ca6d2d0ce6bb48548762ea0f1897ba444286f5c7f3759c7af651`
and the SHA-256 of the local Wrapper JAR
`ad16bca46cb71bb5887c546860d93992aeee35c1fdaf4a242b0a612375d937e0`
match [Gradle's 8.14.8 publisher checksums](https://gradle.org/release-checksums/#8.14.8).
This comparison checks the committed distribution pin and the local JAR.
It does not hash a downloaded distribution ZIP.

[DEC-0001](../../decisions/DEC-0001-backend-build-tool-dependency-management.md#prospective-gradle-8148-amendment)
now records the founder's 2026-12-03 prospective Engineering and Security
**CONFIRM WITH CONDITIONS** and the candidate verification results. The
downloaded distribution matched the publisher digest, Java 21 strict backend
validation passed, and local lock and ordinary JAR checks passed. The 8.14.7 version remains effective. The 8.14.8 candidate is deferred
outside PRODUCT-05 integration. PRODUCT-05A backend implementation requires
restoration and verification of the exact 8.14.7 baseline, including the
scope-specific build-host mitigation recorded in DEC-0001. Keep Java 21,
strict verification and unchanged dependency locks.

## Revision history

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 0.1.2 | 2026-12-03 | Draft | Linked the effective 8.14.7 restoration path and deferred 8.14.8 admission without changing controlled purchase authority. |
| 0.1.1 | 2026-12-03 | Draft | Linked the prospective Gradle 8.14.8 disposition and verified candidate evidence while preserving the effectiveness gate. |
| 0.1.0 | 2026-12-03 | Draft | Recorded founder authorization for 05-D01–05-D04, the 05-D05 provider readiness direction and the unresolved exact Gradle baseline. |
