---
title: Enterprise Fashion eCommerce Roadmap
version: 0.1.0
status: Draft
owner: Product
last_updated: 2026-12-03
authoritative: false
review_cycle: Event-driven
---

# Enterprise Fashion eCommerce Roadmap

The [Approved Product delivery phases](.ai/core/PRODUCT.md#28-version-1-delivery-phases)
govern existing sequencing. This roadmap retains deferred product opportunities
for future review.

## PAYMENT-07 — Delegated Payments and Shareable Payment Requests

**Customer-facing concept:** Pay for Me. **Status:** Planned / Deferred.
**Package identifier:** Provisional.

The founder requested that the project retain this future capability on
2026-12-03. The request authorizes documentation. Feature adoption,
implementation, provider selection and operational activation require separate
governance. The final name is open to Product and UX review. Alternatives include
Delegated Payment, Third-party Payment, Shareable Payment Request, Ask Someone
to Pay and Request Payment.

The initial scope is one authorized Purchaser, one exact purchase context,
one secure shareable Payment Request and one Payer funding the full amount.
It includes eligible method selection, authoritative reconciliation,
duplicate-effect prevention, Purchaser notification and governed Order progression.
For example, children could select Products and prepare a Cart and Checkout,
then share a request so a parent can review and fund the purchase. Any such
journey depends on separately governed authority and applicable age and guardian
requirements.

### Future journey

1. The Shopper selects Products and Variants and establishes Cart intent. The Purchaser opens an authorized Checkout.
2. Checkout obtains current commercial evidence and the applicable payable amount. The Purchaser acknowledges that exact revision and chooses **Ask Someone to Pay**.
3. The platform issues a secure scoped Payment Request. The Purchaser shares its link through a permitted channel.
4. The Payer opens the request. The platform validates the request and the applicable authority before disclosing permitted details. The Payer reviews the exact amount and currency and chooses an eligible method.
5. Before consequential Payment execution, the platform revalidates the purchase, commercial and Inventory evidence. Payment initiates through an admitted and authorized provider and establishes the authoritative outcome from validated evidence.
6. Checkout, Order and Inventory proceed through the applicable governed sequence. The Purchaser receives separate Payment and Order outcome notifications and continues the applicable purchase steps.

Browser redirects, link opening and unverified claims cannot establish Payment
success. Order confirmation requires independent Order-owned evidence.

### Participants and scope

| Participant | Conceptual role |
| --- | --- |
| Shopper | Selects Products and prepares Cart intent. |
| Purchaser | Holds authorized purchase context and resulting Order ownership. |
| Payer | Provides funds for the purchase. |
| Recipient | Receives the Products. |

These roles can coincide or belong to different people. A Payment Request would
convey only narrowly scoped authority for the intended Payment. Funding gives
no automatic Cart or Checkout ownership, Customer Account access, Order
ownership, right to modify an Order or delivery, right to cancel, access to
unrelated personal information or right to redirect a Refund. Operational
Guest, Customer, minor, guardian and other delegated authority policies remain
open.

### Methods and providers

Pay for Me concerns Payment initiation and delegation. Eligible methods may
include Instant EFT / Pay by Bank, credit and debit cards, digital wallets,
Buy Now, Pay Later, and Scan to Pay / QR Code Payments. Keep method, wallet
brand and provider identities separate. Evaluate provider admission, merchant
agreements, Payer eligibility, provider capabilities, method restrictions,
fraud policy, Security and regulatory requirements before offering a method.
For BNPL, eligibility, identity and terms apply to the actual Payer. Provider
support for third-party funding requires verification. Keep the request
provider-neutral unless later governed requirements establish a provider binding.
[DEC-0028](specifications/decisions/DEC-0028-initial-payment-methods-provider-policy.md)
remains Proposed.

### Candidate Payment Request model

Candidate concepts include request identity, Purchaser context, exact Checkout
and commercial revision, authorized amount and currency, creation time,
expiry boundary, revocation evidence, current eligibility, scoped authority,
opaque token reference, original Payment operation identity, authoritative
outcome, and audit and reconciliation evidence. These concepts select no
fields, schema or API.

Candidate lifecycle concepts are Created, Available for Payment, Payment
pending, Payment uncertain, Paid, Expired, Revoked and Invalidated. These
concepts require future governance and remain separate from Cart, Checkout,
Payment, Payment Attempt, Payment Transaction and Order lifecycles. Link
opening may be an observation or audit event. It confers no identity,
Payment authority or successful outcome.

### Security and privacy design review

Evaluate opaque cryptographically secure tokens, generation and custody,
storage and hashing, expiry and revocation, guessing and enumeration
resistance, rate limits and abuse controls. Use merchant-controlled HTTPS
links and minimize disclosures. Assess browser history, referrer and
analytics leakage, sharing-channel exposure, fraudulent links and audit/log
redaction. Exclude raw personal data, credentials and sensitive financial
data from links. Bind purchase, amount and currency on the server and prevent
amount substitution, concurrent charges and duplicate financial effects.
Require applicable independent Security review. Algorithms, token lengths,
lifetimes and operating thresholds remain open.

### Commercial validity and recovery

Revalidate Cart and Checkout revisions, Product eligibility, Pricing,
delivery eligibility and charges, tax or discount evidence, and the final
amount. Account for expired or released holds, insufficient Stock, revoked
requests, completed purchases and unresolved Payment effects. A change that
invalidates reviewed evidence requires renewed acknowledgement or a replacement
request through governed rules. Never silently charge a different amount.
Inventory retains trusted time, availability and hold authority. Link expiry
and hold expiry are separate. Request creation grants no indefinite hold or
automatic extension.

Design for multiple viewers and competing Payers, direct Purchaser Payment
racing delegated Payment, concurrent revocation, duplicate submissions, lost
acknowledgements, provider timeouts, pending outcomes and contradictory
provider evidence. Expiry or revocation cannot erase a possible or confirmed
financial effect. Reconcile the original operation before allowing a
replacement effect. Preserve late success and keep subsequent Order or
Inventory commitment failure explicitly unresolved until governed recovery.
Prevent duplicate successful charges for the same purchase without assuming
distributed exactly-once execution. Automatic refunds, reversals or other
financial compensation require separate authority.

### Notifications and post-purchase questions

- **Purchaser:** Request created, pending Payment where appropriate, authoritative success or failure, request expiry or revocation, Order confirmation and subsequent purchase or fulfilment steps.
- **Payer:** Permitted request details, submission acknowledgement, authoritative Payment outcome and applicable receipt information.

Payment and Order notifications remain distinct. Outcomes originate from their
owners. Copyable links, WhatsApp, SMS, email, in-platform notifications and push
are candidate channels. Defer channel and provider selection, recipient
verification, consent, delivery guarantees and retry policy.

Resolve Purchaser- and Payer-requested cancellation, Refund eligibility,
original source, Refund recipient, partial Refunds, disputes, Chargebacks,
BNPL-specific treatment and notifications to both parties. Evaluate returning
funds through the original source under applicable provider, commercial and
legal requirements. Preserve separate Order cancellation, modification and
Refund destination authority.

### Architecture and PRODUCT-05 compatibility

Recommended direction for later owner review:

| Boundary | Future responsibility |
| --- | --- |
| Checkout | Coordinates purchase and protects the authorized purchase context. |
| Payment | Owns execution, financial evidence and reconciliation. Payment Request financial authority is the recommended placement, subject to future ownership confirmation. |
| Identity and Customer | Establish applicable participant identity, association and scoped delegation. |
| Pricing and Shipping | Supply authoritative commercial calculation and applicable delivery evidence. |
| Inventory | Owns reservation, availability and commitment evidence. |
| Order | Owns Order identity, immutable purchase snapshot and lifecycle. |
| Notifications and frontend | Communicate and present permitted owner outcomes without establishing financial truth. |

Preserve provider neutrality, exact operation identities, owner-local
transactions, authoritative evidence and owner-controlled writes. PRODUCT-05
should avoid unnecessary assumptions that Purchaser and Payer coincide, a Payer
always has a Customer Account, a provider is a method, initiation always comes
from the Purchaser's session, funding confers Order ownership, or all Payment
flows use one interaction. Keep current PRODUCT-05 owner binding and access
controls in force. This entry calls for no nullable identities, authorization
bypasses, unused endpoints, token services, columns or speculative abstractions.

### Dependencies and review gates

Dependencies include functional Checkout, Payment and Order, Inventory
commitment, authoritative commercial calculation, participant authority,
admitted providers, a secure token lifecycle and notification capability.
Product and UX must review the name and experience. Checkout, Payment, Order,
Identity, Customer, Pricing, Inventory, Shipping and Notifications must review
their boundaries. Security, Privacy, Finance and fraud owners must review link
abuse, data disclosure, third-party funding and recovery. Obtain applicable
independent Security and specialist reviews, accessibility evidence, provider
and merchant evidence, and qualified legal/regulatory assessment, including
minor and guardian considerations where applicable. These reviews remain open.

### Separate future opportunities

Split Payment, multiple contributors, Gift My Cart, Sponsored Shopping, Family
Shopping Accounts, Guardian Purchase Approval, Corporate Purchase Approval,
Payment Request History, Payment Request Reminders, Staff-assisted Checkout and
social commerce Payment links remain separate opportunities. Partial funding
and multiple Payers are outside the initial package. Each extension requires
separate commercial, financial, authorization and recovery policies.

## Revision history

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 0.1.0 | 2026-12-03 | Draft | Recorded the founder's future Pay for Me intent and provisional PAYMENT-07 scope for later review. |
