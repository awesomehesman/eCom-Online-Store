---
title: Controlled Storefront Category Search Contract
version: 0.3.0
status: Approved
owner: Search
last_updated: 2026-12-08
authoritative: false
---

# Controlled Storefront Category Search Contract

## 1. Scope and governing requirements

This contract extends the existing [storefront keyword search contract](initial-storefront-keyword-search-contract.md) and [price filtering contract](controlled-storefront-price-filtering-contract.md) to support Category-aware product discovery. It prepares CATEGORY-E as a controlled Search capability under [DEC-0050](../../decisions/DEC-0050-lean-controlled-development-and-integration.md).

| Governing source | Implication |
| --- | --- |
| [Category Domain REQ-CAT-035–037](../../domains/category/category-domain.md) and [BCAT-REQ-040–048](../../backend/category/category-backend.md) | Category owns navigation state and membership evidence. Search consumes bounded owner observations without write authority. |
| [Search Domain REQ-SRCH-012–017 and 021–025](../../domains/search/search-domain.md), [BSRCH-REQ-012–017 and 021–025](../../backend/search/search-backend.md) and [FCD REQ-FCD-005–006, 010–012 and 015–017](../../frontend/storefront/catalogue-discovery.md) | Search owns matching, sorting, and pagination. Category filter applies conjunctively with keyword, Size, Colour, and Price filters. |
| [Product §28.2](../../../.ai/core/PRODUCT.md) and [Architecture §§9–10, 26](../../../.ai/core/ARCHITECTURE.md) | Category-aware discovery requires bounded current evidence from both Product and Category owners. |
| [CATEGORY-D Contract §5](../category/internal-product-classification-and-category-navigation-contract.md) | Category-aware discovery slice requirements and consumption boundary. |

## 2. Category filter semantics

### 2.1 Query parameter

The `categoryId` query parameter accepts the canonical lowercase form of a UUID (version 4, variant 2) identifying a Category root. When present, the response includes only Products that are direct members of the specified Category and whose Category is currently enabled for navigation.

### 2.2 Filter combination

Category filtering applies conjunctively with all other filters:

| Combined with | Behavior |
| --- | --- |
| Keyword (`q`) | Category members matching the keyword terms |
| Size (`size`) | Category members with matching Size variants |
| Colour (`colour`) | Category members with matching Colour variants |
| Price (`minPrice`, `maxPrice`) | Category members with prices in the range |
| All above | All criteria must match simultaneously |

### 2.3 Category eligibility

A Category must be in `ENABLED` navigation state for discovery. The following states produce specific outcomes:

| Navigation State | HTTP Response | Code |
| --- | --- | --- |
| `ENABLED` | 200 OK | (normal search result) |
| `NOT_FOUND` | 400 Bad Request | INVALID_SEARCH_REQUEST |
| `NOT_ENABLED` | 400 Bad Request | INVALID_SEARCH_REQUEST |
| `WITHDRAWN` | 400 Bad Request | INVALID_SEARCH_REQUEST |

This design prevents leaking existence of non-navigable Categories.

## 3. ABCD+Category revalidation protocol

Category-aware search extends the existing ABCD price revalidation with Category observation brackets:

```
PRODUCT_A      → Observe Product candidates and variants
CATEGORY_PRE   → Observe Category navigation + membership for those exact candidates
PRICING_B      → (if price filter) First price observation
PRODUCT_C      → Confirm Product coverage is current
CATEGORY_POST  → Revalidate Category navigation + membership
PRICING_D      → (if price filter) Second price observation
```

### 3.1 Category revalidation requirements

Between CATEGORY_PRE and CATEGORY_POST:
- Navigation state must remain unchanged
- Navigation revision must match exactly
- All membership revisions must match exactly

If any evidence changes between observations, the search fails with `503 SEARCH_UNAVAILABLE`.

### 3.2 Budget allocation

Category observations consume the existing Search deadline (500ms) without adding time:
- Maximum 100 Product IDs per Category batch
- Maximum 2 batches per request (200 cumulative memberships)
- Maximum 2 navigation observations per request

## 4. Cursor binding

Version 4 cursors bind:
- Search terms
- Size filter (or empty)
- Colour filter (or empty)
- Exact Category ID
- Navigation revision at cursor creation
- Sort order
- Page size
- Result set hash

A v4 continuation without `categoryId` returns `400 INVALID_SEARCH_REQUEST`. An eligible Category
or cursor scope that differs from the original returns `409 SEARCH_RESTART_REQUIRED`. A selected
Category that is currently ineligible yields the same closed 400 as other non-navigable Categories.

Combined Category+Price requests use a variant v4 cursor that also binds price range.

## 5. HTTP interface extension

### 5.1 Query parameters

| Parameter | Type | Constraints | Default |
| --- | --- | --- | --- |
| `categoryId` | UUID string | v4, variant 2 | (none) |

### 5.2 Response

No changes to the response structure. The `source`, `coverage`, and `currentness` fields indicate revalidation status.

### 5.3 Error responses

| Condition | Status | Code |
| --- | --- | --- |
| Invalid categoryId format | 400 | INVALID_SEARCH_REQUEST |
| Category not found/eligible | 400 | INVALID_SEARCH_REQUEST |
| Category evidence unavailable | 503 | SEARCH_UNAVAILABLE |
| Category evidence changed | 503 | SEARCH_UNAVAILABLE |
| Version 4 cursor without categoryId | 400 | INVALID_SEARCH_REQUEST |

### 5.4 Controlled selector navigation transport

The [Approved OpenAPI companion](controlled-storefront-category-navigation.openapi.yaml) defines
`GET /api/v1/search/categories`. The route is registered only in the isolated controlled
composition. It accepts no parameters and supplies no operational Staff authority.
The server binds the controlled Search-selector principal to `OBSERVE_ROOTS`, the controlled
taxonomy and the exact `SEARCH_CATEGORY_SELECTOR` purpose before Category opens its owner transaction.

Return one complete Category-owned snapshot as `{items, coverage: "COMPLETE"}`, with only
`categoryId` and `label` per item. Enabled roots may have zero Products. Exclude created
roots without enablement and withdrawn roots. Use Category's comparison-key order with public
ID tie-breaking. Return at most 100 items. The 101st database row is an overflow sentinel.
Preserve Category's shared two-permit admission, owner execution limit, terminal JDBC timeout
checks and cleanup quarantine. No alternate authority or database read is introduced.

An empty complete result is HTTP 200 with an empty list. Denied, contradictory, incomplete,
timed-out and excess evidence produces the same closed 503 Problem Details without partial
items. Unsupported query parameters produce a closed 400. All outcomes carry server-owned
correlation, no-store and no-referrer headers. The client validates the full shape, rejects
duplicate identities, and keeps Draft and applied Category identity separate.

Threat controls for the isolated route cover closed redacted errors, exact purpose-bound
authorization, bounded PostgreSQL execution, and text-only Angular rendering of labels.
Production ingress, release review and activation remain deferred.

### 5.5 Controlled storefront Category browsing

The isolated storefront shell exposes the validated enabled-root menu and shares its
in-memory navigation observation with Search and Category browsing. A successful empty
root list, loading and unavailable or malformed evidence remain distinct. Reload the
observation on explicit retry or when Category Search rejects an applied scope.
There is no polling, persisted taxonomy or category slug.

The controlled route `/categories/:categoryId` accepts the same canonical Category ID.
Resolve the heading and document title from validated Category navigation. Initial entry,
refresh, and Category changes browse by exact Category without a keyword. Navigation to
a different Category discards the previous result, request and continuation. Invalid or
non-eligible Categories remain on their original URL with safe recovery.

The route Category is fixed. Search filters, sorting, same-Variant matching, pagination
and results reuse the Search experience. Apply and optional filter removal retain the
route Category, and Reset restores Category-only browsing. Failed current evidence clears
results and prevents reuse of a stale continuation. Unrestricted Search is an explicit
navigation link. Product, Variant, Cart and Checkout retain their existing authority.

## 6. Acceptance criteria

| ID | Criterion | Trace |
| --- | --- | --- |
| E-AC-01 | Category-only search returns only direct members of the enabled Category | REQ-SRCH-012, BSRCH-REQ-012 |
| E-AC-02 | Combined Category+keyword search applies both filters conjunctively | REQ-SRCH-013, BSRCH-REQ-013 |
| E-AC-03 | Combined Category+Size+Colour search filters by membership and attributes | REQ-SRCH-014, BSRCH-REQ-014 |
| E-AC-04 | Combined Category+Price search revalidates both Category and Price evidence | REQ-SRCH-015, BSRCH-REQ-015 |
| E-AC-05 | Non-enabled Category returns 400 INVALID without leaking existence | REQ-SRCH-016, BSRCH-REQ-016 |
| E-AC-06 | Category evidence change between PRE and POST returns 503 | REQ-SRCH-017, BSRCH-REQ-017 |
| E-AC-07 | V4 cursor binds Category ID and navigation revision | BSRCH-REQ-021 |
| E-AC-08 | Continuation with changed categoryId returns 409 RESTART | BSRCH-REQ-022 |
| E-AC-09 | V4 cursor without categoryId parameter returns 400 INVALID | BSRCH-REQ-023 |
| E-AC-10 | Empty result for no matching members returns empty items array | REQ-SRCH-025, BSRCH-REQ-025 |

## 7. Implementation status

| Component | Status | Notes |
| --- | --- | --- |
| SearchCategoryEvidence interface | ✅ Implemented | v0.1.0 |
| ObserveSearchCategoryEvidence | ✅ Implemented | Category-owned exact batch path |
| SearchCategoryAccounting | ✅ Implemented | v0.1.0 |
| SearchStorefrontProducts.search() | ✅ Extended | categoryId parameter |
| SearchCursorCodec v4 | ✅ Implemented | Category and Category+Price markers |
| StorefrontSearchController | ✅ Extended | categoryId query parameter |
| Backend integration tests | Implemented | CATEGORY-E4 consolidated PostgreSQL qualification |
| Frontend integration | Implemented | CATEGORY-E3 selector and CATEGORY-E4 browser journey |
| Category browsing route and menu | Implemented | CATEGORY-F controlled consumer of existing navigation and Search |

## Revision history

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 0.1.0 | 2026-12-07 | Draft | Initial controlled Category Search contract. |
| 0.2.0 | 2026-12-08 | Draft | Added controlled root navigation transport for the Search selector. |
| 0.2.1 | 2026-12-08 | Draft | Corrected observation order and clarified the canonical Category ID and continuation outcomes. |
| 0.3.0 | 2026-12-08 | Approved | Recorded controlled Category browsing and corrected frontend implementation status. |
