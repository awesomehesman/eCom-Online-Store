# Controlled Cart Contract

Draft v0.1.0, 2026-12-03. The [paired OpenAPI](controlled-cart.openapi.yaml)
defines the controlled HTTP representation. DEC-0013 and operational Cart
policy remain gated.

## Current founder authorization

On 2026-12-03, in the current correction request, the project founder stated:

> I confirm 04A-D01–04A-D05 as recommended,
> including all stated security conditions and
> deferred operational capabilities.
>
> Record this confirmation as the current
> attributable founder authorization.

This current confirmation governs the isolated scope described below.
Applicable independent review and operational activation remain gated.

## Authority and lifecycle

The test runtime provisions a synthetic owner. An explicit one-time bootstrap
code from the local runner must be consumed before an immutable deadline. The
runner supplies a 10-minute fixture lifetime, and the test server measures it
with its trusted clock. The handler rejects the exact deadline and later,
and consumes the code atomically before provisioning. An accepted code
establishes an opaque, server-held owner grant with
an HttpOnly, Secure, SameSite=Strict browser session cookie. Spring Security
requires its CSRF cookie and header for POST and the handler requires the exact
loopback HTTPS Origin. The server derives the owner and Cart from the grant. Each operation supplies
its expected Cart identity as a mismatch check only and receives the exact
Cart and operation identities in its outcome.
Only a granted owner can observe intent or submit a command. The production
artifact contains no bootstrap code, Cart HTTP endpoint or synthetic authority.

Each controlled owner has one active Cart. Cart and item state survives page
reload and application service or adapter reconstruction. Grant state is scoped
to the isolated running process. A new demo starts fresh. The test composition
bounds intent to 20 distinct items and quantities from 1 to 99. These are
controlled test values. Operational expiry, retention, merge, change of owner
and clearing are deferred.

## Intent, reconciliation and ordering

An item is keyed by the exact Product and Variant pair. ADD creates one item.
A fresh duplicate conflicts. REPLACE sets an absolute positive quantity.
REMOVE uses zero as its explicit command sentinel and removes only the exact
item. Current Product eligibility is required for ADD and REPLACE. REMOVE
remains available after withdrawal.

A writable READ COMMITTED transaction locks the owning Cart row. It compares
the operation identity and full intent against immutable evidence, then
compares the expected revision before applying a fresh operation. Mutation,
revision increment and evidence commit together. Exact replay returns the
historical COMMITTED outcome without reapplying a change. Reusing an operation
identity for incompatible intent returns CONFLICT. A caller reconciles
UNRESOLVED using the original intent. ABSENT permits repeating that same
identity for an intent still held in memory. A restored tab hint can query
the outcome only. After confirmed absence from a restored hint, the user
must review current Cart state and initiate any new change explicitly. A separate GET establishes current Cart state.

## Commercial observations

Product remains authoritative for publication and exact Variant eligibility.
Eligibility is evaluated before the Cart transaction. Changes after the
observation can affect later presentation and must be revalidated where
governed. There is no cross-owner transaction. Cart owns exact references and
intended quantities. It stores no displayed Product details, Price or Stock.
The storefront independently reads the existing Product and Commercial Detail
contracts for current presentation. It withholds unsupported facts and retains
intent. Confirmed positive availability conveys no guarantee for the intended
quantity. Cart reads and writes create no Stock reservation or commitment,
change no on-hand Stock and do not reduce Available-to-Sell.

The client holds one uncertain operation at a time. It may retain the exact
operation in tab-scoped storage keyed by the Cart identity from an authorized
read. This hint carries no ownership or mutation authority. It is discarded on
confirmed resolution, verified concealment or an observed Cart change.
The client bounds raw JSON parsing and rejects duplicate members, open
schemas and mismatched outcome identities. The Cart itself is always read from PostgreSQL.

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 0.1.0 | 2026-12-03 | Draft | Recorded the controlled owner, lifecycle, mutations and reconciliation with the current attributable 04A-D01–04A-D05 founder confirmation. |
