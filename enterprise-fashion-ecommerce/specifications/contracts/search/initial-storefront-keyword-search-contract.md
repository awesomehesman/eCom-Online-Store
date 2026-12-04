---
title: Initial Storefront Keyword Search Contract
version: 1.0.0
status: Approved
owner: Search
last_updated: 2026-12-04
authoritative: false
review_cycle: Event-driven
---

# Initial Storefront Keyword Search Contract

## 1. Purpose and authority

SEARCH-01 governs one controlled anonymous storefront journey under [Product §28.2](../../../.ai/core/PRODUCT.md). A visitor searches current eligible Product descriptions and opens existing Product detail. The [paired OpenAPI contract](initial-storefront-keyword-search.openapi.yaml) defines the wire contract. This companion defines workflow, ownership and acceptance. Both are approved for bounded controlled implementation under [Decisions §§5, 16–19](../../../.ai/core/DECISIONS.md) and [API Standards §§63–64](../../../.ai/backend/API.md).

Effective boundaries are inherited from [Search Backend §§2–7](../../backend/search/search-backend.md), [Search Domain](../../domains/search/search-domain.md), [Catalogue Contract §§3–6](../product/initial-product-catalogue-contract.md), [DEC-0042](../../decisions/DEC-0042-product-publication-acceptance-and-visibility.md), [Architecture](../../../.ai/core/ARCHITECTURE.md), [Security](../../../.ai/core/SECURITY-STANDARDS.md), [Database](../../../.ai/backend/DATABASE.md), [Storefront Catalogue Discovery](../../frontend/storefront/catalogue-discovery.md), [Angular](../../../.ai/frontend/ANGULAR.md) and [Accessibility](../../../.ai/frontend/ACCESSIBILITY.md). DEC-0042's controlled publication scope and operational gates apply.

## 2. Ownership and currentness — SEARCH-D03

Search owns query interpretation, ranking policy for this slice (fixed order), result shaping, paging and outcome mapping. Product owns candidate traversal, descriptive evidence, publication and withdrawal. A Product-owned application read capability supplies a bounded, ordered batch of public `productId`, `name` and `description` with complete/exhausted, unavailable or error outcome. Product keeps raw candidates, persistence and evidence identifiers internal. Search uses this read via an application port and adapter.

For one response, Product owns a single coherent read boundary covering ordered candidate membership and exhaustion, exact revisions and projection, and final publication authorization. Use a single consistent Product transaction view for traversal and projection, with final authorization under the existing Product ordering rules. Product must establish that the final authorization validates the same view, including candidate membership and exhaustion. Rechecking only the returned IDs cannot establish completeness. If the existing composition cannot establish this guarantee, the controlled path must return 503. Product reuses the Product catalogue projector and `ProductPublicationOperations.authorizeVisibility` for the final ordered batch. Revalidate the exact candidate revision and publication evidence within the Product-owned ordering boundary. Project current authorized content only. Conceal confirmed non-visible, absent and withdrawn entries. Use current authorized media if the reused projector needs it internally. This response exposes no media. A stale or conflicting candidate that cannot be resolved to a current authorized representation, incomplete traversal, or unavailable authority invalidates the whole response. Recheck on each request. A publication change, including a new candidate or a withdrawal, that is ordered before the common view must be reflected in it. If a concurrent change prevents establishing a complete, coherent view under the Product ordering rules, return 503 with no results. Changes ordered after that view can affect later requests. A response represents evidence at that boundary, and detail independently revalidates under its existing contract.

## 3. Matching — SEARCH-D01

Match only public Product-level `name` and `description`. Normalize query and fields by applying NFC, mapping runs of Unicode White_Space to one U+0020, trimming, lowercasing with Java 21 Locale.ROOT and applying NFC again. Pin the behavior to the admitted Java 21 baseline in fixtures. This is descriptive matching only. Each distinct space-delimited query term must be a literal substring of either field. Terms may match across fields, and order and repetition have no effect. Punctuation is literal. Accents, scripts and compatibility distinctions are preserved under the specified normalization. There is no stemming, transliteration or confusable folding.

Require 2–80 Unicode code points in normalized text and at most 8 terms before deduplication. Bound decoded raw input at 320 UTF-8 bytes before normalization and enforce post-normalization bounds. Reject malformed UTF-8, unpaired surrogates, Unicode format characters, and controls except recognized whitespace. Whitespace-only, missing, invalid and overlong queries yield 400. The UI withholds submission of blank input and provides validation feedback for explicit invalid submissions. A valid query with zero current matches returns an explicit empty result.

## 4. HTTP, ordering and pagination — SEARCH-D02

The paired OpenAPI contract defines the anonymous retrieval operation, parameters, closed response schemas and problem outcomes. A complete result describes the checked bounded source at the Product authorization boundary. The backend deterministically interprets criteria under §3. Omit raw query echoes, global totals, raw candidate positions and private provenance. Detail stays at the existing Product route. Results establish no commercial fact or downstream authority.

Order by public Product ID ascending using unsigned UTF-8 byte ordering, consistent with existing Product traversal. The unique ID resolves ties. Every request recomputes the complete bounded ordered matched set. A cursor is a versioned, canonical base64url encoding of a public anchor ID and a SHA-256 change marker over unambiguously length-framed normalized unique sorted terms, effective page size, fixed scope/order version and the ordered list of matched public IDs and response names. This deterministic, unkeyed JDK digest checks consistency only and provides neither confidentiality nor authenticity. Derived query information may be susceptible to guessing. Treat the complete cursor as potentially sensitive derived query data and apply the raw-query redaction rules equally to the cursor at every request and telemetry boundary. No cursor establishes authorization. The design introduces no signature, key or token store. Treat requests and cursors as untrusted. Revalidate all visibility, verify the marker against current state and require a current matching anchor before returning the suffix. A client that constructs another valid anchor can only navigate the same newly revalidated public set.

Cap cursor input at 512 ASCII bytes and require a strict canonical encoding, supported version and the existing Product ID constraints. Malformation is 400. A well-formed cursor with incompatible query, size, changed exposed result set, or missing anchor yields generic 409 restart required. Publication changes that affect the exposed ordered matches invalidate continuation. Changes that leave those matches and names identical allow continuation after revalidation. No continuation is emitted beyond the last authorized match.

Confirmed empty is 200 with empty items and null cursor. Known source unavailability, a qualification budget failure or unresolved currentness yields 503 with no partial items. Use 429 for request admission throttling and 500 for unexpected internal errors. Problem Details expose stable codes and safe correlation only. All outcomes carry `Cache-Control: no-store`.

## 5. Workload and privacy — SEARCH-D04

Controlled qualification ceilings per request are 4 KiB raw query string, 100 fully inspected raw Product candidates, 10,000 code points combined per candidate's descriptive fields, 50 returned items, 64 KiB encoded successful body and 500 ms end-to-end response budget.

Product reads at most four ordered candidate windows. The first three request up to 25 rows each and advance from the last row using the existing ordering. A short window proves exhaustion in the coherent Product view. If all three are full, the final window requests up to 26 rows. The extra row is an existence-only sentinel, with no matching, projection or authorization of that row. It is outside the 100-candidate inspection ceiling and inside the 101-row candidate retrieval ceiling. The ceiling bounds rows returned from candidate traversal SQL, including the sentinel. It does not count supporting authorization evidence rows or assert a physical database scan limit. Those reads must be bounded by exact subject and validated statement, lock and execution budgets.

With 99 candidates the final window returns 24 rows and establishes exhaustion. With 100 it returns 25 rows and establishes exhaustion because the requested limit is 26. With 101 or more it returns 26 rows, establishing that the source exceeds controlled coverage. Return 503 and expose no partial page, candidate count or sentinel. The same 503 applies when the source cannot establish exhaustion, currentness or coherence within budget. Each of the 100 inspected rows is counted whether visible or concealed.

Use a no-queue, two-request controlled concurrency ceiling across the full execution lifetime. Excess requests receive 429. Enforce the remaining budget at every Product read and authorization step, with bounded database statement and lock waits. On response deadline, stop further work, request cancellation and return 503 if a response is still possible. A deadline or cancellation request is not proof that database or worker execution has stopped. Hold the admission permit until underlying work has actually terminated and transaction rollback or completion, statement and result-set closure, and connection and worker cleanup are confirmed. Cancellation uncertainty retains the permit and keeps capacity unavailable. Timed-out work still counts toward the two-request ceiling. No retries or detached background work may outlive the request budget, and no queue can accumulate waiting work. Test lock-wait bounds and transactional isolation. No unbounded wildcard SQL, external search, or direct Search storage access.

Keep the term and cursor in transient component/request memory. No raw terms or cursors in browser routes or persistent storage, logs, audit, traces, metrics, error details or recorded browser artifacts. Configure and test identical redaction for raw queries and complete cursors at all request and telemetry boundaries, including gateways, access logging, web/server handlers, tracing and telemetry exporters, before enabling the GET endpoint in a deployment. Disable response caching and set an appropriate no-referrer policy for the search journey. Use aggregate outcome and duration counters plus a safe correlation ID, with no criteria or identity labels. Clear abandoned response state when starting a different search. No cookies, session creation, identity inference or tracking.

Operational activation separately requires approved anonymous edge workload controls and load/capacity evidence, reviewed proxy and telemetry redaction, an authorized current Product source and eligible catalogue, and applicable release approval. SEARCH-D04 numerical limits apply exclusively to controlled qualification and establish no operational capacity or rate policy.

## 6. Controlled acceptance — SEARCH-D05

| ID | Executable criterion | BSRCH coverage |
|---|---|---|
| SEARCH-AC-01 | Unit and HTTP tests prove NFC/case/whitespace treatment, literal matching across both fields, Unicode bounds, invalid and duplicate inputs, and no matches from Variant, media, private or commercial fields. | 006–011, 013–016 |
| SEARCH-AC-02 | PostgreSQL/HTTP tests prove stable order, default/max paging, exact anchor continuation without duplicates, query and page-size mismatch, malformed cursors, and a restart when the publicly visible set changes. Verify forged markers never confer authority and valid continuation still requires current Product visibility. | 015–018, 025–028 |
| SEARCH-AC-03 | Real Product publication composition proves current visible matches, concealment after withdrawal, stale same-revision projection handling, and no stale names or ineligible content when Product cannot confirm an exact representation. Coordinate a concurrent publication or withdrawal around the Product read boundary and prove coherent coverage or 503, including a newly eligible entry outside the initial candidate set. | 008–011, 024–025, 032–033 |
| SEARCH-AC-04 | Real HTTP tests distinguish verified empty, invalid query, 409 restart, authority unavailable, unresolved evidence, and unexpected failure. No temporary failure returns partial data or a deceptive empty result. | 017–018, 021, 023–025 |
| SEARCH-AC-05 | Controlled tests exceed byte, term, candidate, time and concurrency caps, prove exact 99/100/101 candidate handling and no more than 101 candidate rows retrieved or 100 inspected. Hold two timed-out workers with unresolved cancellation, assert every excess request returns 429, and admit new work only after actual termination and cleanup. Inspect all request and telemetry surfaces with synthetic markers for absence of raw queries and complete cursors. | 034–039, 041–044 |
| SEARCH-AC-06 | Browser against real PostgreSQL-backed controlled runtime searches as an anonymous visitor, pages while retaining the term transiently, opens existing Product detail, shows distinct empty/unavailable states, and suppresses older responses after a new search. Verify withdrawal and stale continuation through HTTP and browser. | 017–018, 021, 023–025, 033–034, 040 |
| SEARCH-AC-07 | Keyboard and accessibility qualification exercises labeled search input, submission, loading/status announcements, result links, focus after paging or restart, and retry. No keystroke-triggered network requests. Check WCAG 2.2 AA with automated and manual interaction evidence. | 040 |
| SEARCH-AC-08 | Architecture tests enforce Search → Product public application boundary and absence of direct Product storage access. Inspect the normal bootJar and frontend build for fixture isolation and verify that normal runtime does not expose controlled Search authority. Regress existing Catalogue and detail contracts. | 021, 033–039, 042 |

## 7. Decisions and exclusions — SEARCH-D06

On 2026-12-04 the project founder confirmed SEARCH-D01 through SEARCH-D06 as proposed in v0.1.1 and authorized preparation of the synchronized Markdown and OpenAPI contracts for bounded controlled implementation. SEARCH-D04 applies exclusively to controlled qualification. This confirmation records founder direction for the exact scope. The subsequent capacity-specific adoption disposition is recorded below.

### Accountable adoption — 2026-12-04

The project founder, acting in the six appointed internal capacities, issued **CONFIRM WITH CONDITIONS** for the synchronized v0.1.2 Draft pair and the SEARCH-01 Final Accountable Adoption Package. This approval is effective on 2026-12-04 for the bounded controlled contract synchronized as v1.0.0. It authorizes subsequent bounded SEARCH-02 backend implementation within the following conditions.

| Capacity | Attributable disposition and conditions |
|---|---|
| Product | Confirmed bounded visitor-facing keyword discovery and preservation of broader Phase B requirements. |
| Search | Confirmed matching, ordering, pagination, coverage and failure semantics. |
| Architecture | Confirmed keyword search as a controlled development slice under Architecture §§28.1–28.2. Category and Price filtering, Attribute and Product Variant filtering where supported, and selectable sorting remain required for the broader initial Search baseline. Product retains coherent source traversal, projection and publication authorization. |
| Security | Confirmed the bounded THR-01–THR-12 threat-model disposition and proposed controls for isolated synthetic qualification. Acknowledged residual risks. Implementation evidence remains required. |
| Data/Privacy | Confirmed purpose-limited transient processing, equal query and complete-cursor protection, redaction and synthetic-only qualification. |
| Platform | Confirmed controlled runtime isolation, workload ceilings, two no-queue execution permits, deadlines, and permit release after confirmed termination and cleanup. |

The reviewed threat model covers malformed input and injection, cursor misuse, unauthorized disclosure and stale publication, privacy and diagnostic leakage, workload and cancellation uncertainty, ownership bypass, unintended exposure and unsafe rendering. Security's disposition applies to this controlled design. Retain all eight §6 acceptance obligations, applicable human and independent reviews, and security validation gates. No operational activation, production data processing, new dependencies or broader Search completion is authorized.

Defer external search engines, dependencies, personalization, analytics, visitor tracking, facets, advanced filtering, fuzzy matching, recommendations, merchandising administration, protected search, new Pricing or Stock authority and operational activation. No Search index, schema migration, live Identity capability, or substitute publication authority is in scope.

## Revision history

| Version | Date | Status | Change |
|---|---|---|---|
| 0.1.0 | 2026-12-04 | Draft | Proposed bounded anonymous keyword search and controlled acceptance. |
| 0.1.1 | 2026-12-04 | Draft | Clarified cursor privacy, Product coverage and authorization boundaries, and termination-based admission accounting. |
| 0.1.2 | 2026-12-04 | Draft | Recorded founder confirmation of v0.1.1 and paired the OpenAPI Draft. Preserved concurrence, adoption, qualification and activation gates. |
| 1.0.0 | 2026-12-04 | Approved | Recorded the founder’s six accountable dispositions and adopted the synchronized controlled contract. Preserved all acceptance, review and operational gates. |
