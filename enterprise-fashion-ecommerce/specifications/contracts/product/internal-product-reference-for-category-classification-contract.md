---
title: Internal Product Reference for Category Classification Contract
version: 0.1.2
status: Approved
owner: Product
last_updated: 2026-12-08
authoritative: false
---

# Internal Product Reference for Category Classification Contract

## 1. Scope and authority

This proposed in-process, read-only contract supplies exact Product evidence to the [controlled Category classification boundary](../category/internal-product-classification-and-category-navigation-contract.md). Product retains stable identity, lifecycle and publication authority under [REQ-PRD-001–006, 020–024 and 045](../../domains/product/product-domain.md) and [BPRD-REQ-012, 020–023 and 031–032](../../backend/product/product-backend.md). Category retains classification and navigation authority. Currentness follows [Architecture §§9–10, 26 and 40](../../../.ai/core/ARCHITECTURE.md). There is no HTTP operation, wire schema, mutation, Product-side classification store or operational authorization grant in this contract.

## 2. Exact Product observation

A trusted internal caller presents the exact stable Product ID and a verified caller context bound to the classification evidence purpose. Product validates authority for that exact subject and purpose before lookup. A Category grant cannot grant Product access. On 2026-12-07 the Product owner approved this exact binding and the committed `(ProductId, ProductLifecycle, ProductRevision)` envelope for isolated development under DEC-0050. Contract approval is now recorded: this v0.1.2 contract is Approved for the bounded controlled integration scope.

| Outcome | Evidence |
| --- | --- |
| `FOUND` | Canonical Product ID, canonical Product-owned lifecycle, and the existing Product representation revision read together from the same committed Product parent-row snapshot. This versioned tuple is the proposed classification evidence identity. |
| `NOT_FOUND` | Reliable committed absence for the exact authorized Product ID. |
| `DENIED` | Missing, invalid, or mismatched authority. No existence detail. |
| `INVALID_INPUT` | Invalid request or noncanonical Product identity. |
| `UNAVAILABLE` | Unknown, stale, missing, contradictory or unverified owner evidence, failed read or unresolved cleanup. No positive or negative existence claim. |

The controlled proposal uses confirmed `DRAFT` or `PUBLISHED` lifecycle evidence to permit a new Category assignment. `ARCHIVED` becomes ineligible for new assignment. Existing membership and history are retained until a governed Category operation resolves them. Product owns the facts; Category applies the adopted classification rule. Product lifecycle alone does not prove current publication eligibility. Classification removal remains available under its own Category authority using retained exact membership when Product positively confirms absence or archival. This is not a route to attach a missing Product.

The proposed v1 evidence value is the typed tuple `(ProductId, ProductLifecycle, ProductRevision)`. The lifecycle field distinguishes a lifecycle-only write with an unchanged representation revision. Repeated observations of equal facts can have the same tuple. It carries neither a monotonic lifecycle generation nor an observation timestamp, publication epoch, grant, or proof of later currentness. Validate and compare all fields. Keep this value internal and persist the exact values used with the operation.

Add one Product-owned, purpose-authorized exact parent-row observation in its own bounded read transaction. Select only the ID, lifecycle and stored representation revision together. Require canonical exact identity and valid typed lifecycle and revision. A missing revision, including an unbackfilled structural row, or malformed/inconsistent fields yield `UNAVAILABLE`. This metadata read uses the sanctioned stored representation identity and does not rehash or attest the full aggregate. If a requirement later needs full aggregate or intervening transition verification, qualify a separate bounded mechanism. No new persisted version column or counter is required for this proposed point-in-time contract.

Product completes its read transaction before returning evidence. The Category command records the original evidence tuple and checks Category-local revisions, authority and target eligibility when it writes. These separate transactions establish a Product observation followed by a Category decision. They do not establish atomic cross-owner currentness at Category commit. If policy requires Product lifecycle to remain unchanged through Category commit, the proposed contract is insufficient and implementation of that stronger rule requires a separately approved coordination mechanism. Unknown state never authorizes new assignment. No direct schema access, cross-owner foreign key or distributed write transaction is permitted. Limit each fresh command to one observation of one exact Product ID, returning at most one parent row. Share the enclosing 500 ms response budget, 450 ms work deadline and remaining lock and cleanup limits in the Category contract. No fallback aggregate read or retry.

## 3. Publication and discovery evidence

Classification does not need a publication decision to assign a confirmed Draft or Published Product. A discovery consumer must separately obtain current Product-owned publication and visibility evidence for the exact Product representation and discovery context, using the governed Product-owned Catalogue/Search boundary. Confirmed concealment or withdrawal excludes the Product; unavailable or conflicting evidence cannot establish a complete positive or empty discovery result. Product may expose a bounded positive discovery projection only after current authorization. It must not expose an unpublished representation, unpublished variant, protected evidence or a status-based substitute for publication authority.

A classification reference, visible Product representation, or current Category placement supplies no Pricing, Inventory, Cart, Checkout or purchase authorization. The optional combined discovery evidence is a later CATEGORY-E consumer contract, with its own currentness, privacy and workload qualification.

## 4. Source findings and future acceptance

| Existing source | Reuse and limit |
| --- | --- |
| `ProductId`, `ProductLifecycle`, `ProductRevision` | Reuse the existing value types. `ProductRevision.of` fingerprints representation content and omits lifecycle by design. Equal representations can repeat a revision. |
| `PostgresProductPersistenceAdapter.updateLifecycle` and aggregate reconstruction | The lifecycle update predicates on the stored revision and changes only `lifecycle`. Aggregate reconstruction validates a stored digest against the representation and permits some pre-V5 structural rows with no stored revision. The proposed narrow read is distinct from aggregate reconstruction and leaves those legacy rows unavailable for classification evidence. |
| `ProductEvidenceService.observe` with `ProductEvidenceEvent.Purpose` | Reuse the owner-transaction pattern. Current purposes are content and media and do not expose a general classification reference. |
| `ProductCatalogueQueryService.detail` and `checkoutEligibility` | Preserve Catalogue concealment and exact Checkout variant authorization. A concealed Catalogue request cannot adjudicate Product existence for classification. |
| `ReadSearchableProducts`, `PostgresSearchableProductRead`, `ProductSearchSourceAdapter` | Reuse Product-owned, currently authorized descriptions and eligible Variant tuples for later discovery. Candidate traversal omits some lifecycle states and cannot establish protected Product existence. |

Future acceptance runs against real PostgreSQL. Verify exact canonical identity and committed revision facts for Draft, Published and Archived Products, reliable absence, denial before lookup, and failure or contradictory evidence returning unavailable. Use explicit transaction barriers in real PostgreSQL. Complete Product observation of DRAFT, commit the existing Product publication lifecycle transition before releasing Category to write, then prove that Category records the original DRAFT tuple and a fresh Product read sees PUBLISHED with the same representation revision. For an ineligible successor, use a governed transition if available or an explicitly test-scoped fixture update to ARCHIVED. Prove that the earlier decision records its observed tuple, a fresh assignment is ineligible, and current discovery excludes the Product. Also inject unavailable Product evidence before the write and prove zero Category effects. Verify Product publication concealment and current Variant authority independently, including a Product in Published lifecycle whose current visibility is withheld. Inspect production artifacts for test authority isolation.

## Revision history

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 0.1.0 | 2026-12-06 | Draft | Proposed the minimal Product-owned internal reference and separate current discovery evidence boundary. |
| 0.1.1 | 2026-12-06 | Draft | Specified the existing revision and lifecycle evidence tuple, point-in-time semantics and bounded observation qualification. |
| 0.1.2 | 2026-12-07 | Approved | Recorded Product approval of the exact controlled caller binding and reference envelope. |
