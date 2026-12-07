---
title: Controlled Storefront Price Filtering Contract Amendment
version: 1.2.2
status: Approved
owner: Search
last_updated: 2026-12-06
authoritative: false
---

# Controlled Storefront Price Filtering Contract Amendment

## 1. Scope and lifecycle

PRICE-01 adopts the controlled design for an additive successor to the [Approved Search v1.1.0 pair](initial-storefront-keyword-search-contract.md) at baseline `9d55d00fbdd9e072854551d0e8cf5bb798b4da0b`. The [paired OpenAPI](controlled-storefront-price-filtering.openapi.yaml) proposes the wire delta and unchanged response shape. The Approved v1.1.0 pair continues to govern the executable Price-free route until controlled Price contract acceptance and cutover. This successor governs controlled implementation. At the governed cutover the successor becomes the wire contract and keeps Price-free behavior compatible; the v1.1.0 pair is retained as historical evidence. Documentation Standards §8 and API §§64.1–64.3 govern the synchronized pair.

[Product §28.2](../../../.ai/core/PRODUCT.md), [Architecture §§28.1–28.2](../../../.ai/core/ARCHITECTURE.md), REQ-SRCH-013/019, BSRCH-REQ-013/019/025 and BPRC-REQ-018/019 govern this controlled journey. [Accepted DEC-0043](../../decisions/DEC-0043-initial-v1-base-price-assignment-policy.md) supplies exact Variant ZAR Base Price meaning. [DEC-0044](../../decisions/DEC-0044-variant-base-price-operational-authorization.md) bounds synthetic Pricing effects. Category, new dependencies, merchandising, facets, Price sorting, price display, taxes, discounts, conversion, final payable amounts and operational activation are excluded.

## 2. Request and matching

On the existing GET operation, propose the distinct case-sensitive parameters `minPrice`, `maxPrice`, and `currency`. Each may occur at most once after existing strict decoding. Require `currency=ZAR` exactly when either bound is supplied. A supplied bound matches the entire decoded ASCII string:

```text
^(?:0|[1-9][0-9]{0,29})(?:\.[0-9]{1,30})?(?![\s\S])
```

Length is 1–61 bytes, with up to 30 integral and 30 fractional digits and at most 60 digit positions. Reject empty strings, signs, exponents, leading zeros except the single integer digit zero, whitespace, comma separators, non-ASCII digits and unsupported currencies. Reject minimum greater than maximum numerically. Zero is a valid query bound; governed Base Prices remain strictly positive. Both endpoints are inclusive. For absent bound, omit that comparison. A valid bound can satisfy the existing requirement for at least one criterion. A supplied invalid keyword or other invalid criterion still returns 400.

Money and V8 use exact BigDecimal/PostgreSQL NUMERIC with no universal governed precision or scale. The proposed 30/30 search-specific limit takes the existing Pricing PostgreSQL exact round-trip fixture as a bounded qualification input. It restricts this interface without changing stored Money. Parse exact decimals and use numerical comparison equivalent to `BigDecimal.compareTo`. Strip only insignificant fractional trailing zeros and emit canonical plain ASCII decimal text, with all permitted zero forms canonicalized to `0`. Thus `25`, `25.0` and `25.00` bind equal criteria. No floating-point arithmetic, rounding, exponent formatting or conversion.

Match keyword terms at Product level. A Price-bearing hit requires **one currently Product-eligible Variant** satisfying all supplied Variant criteria. Product supplies the exact internal Variant identity and attribute/applicability tuple. Pricing supplies that same pair's proven current ZAR Base Price. Confirmed missing or withdrawn prices do not match. If unresolved evidence for an otherwise qualifying Variant prevents determining whether its Product matches, return 503 without partial results. A Product with an independently proven qualifying Variant already has determined membership, but structural batch faults, stale evidence, or inability to validate whole-request currentness remain blocking. Confirmed attribute non-matches require no price observation.

Example: BLACK Size M at ZAR 800 and BLACK Size L at ZAR 500 do not match Size M + BLACK + maximum ZAR 600. Likewise, a matching Price belonging to a concealed, ineligible or different Product's Variant cannot contribute. The public item remains the Product ID and name. Publish no amount, Variant ID, head identity, Pricing provenance or purchase-eligibility claim.

## 3. Cross-owner observation

Use the [Product-owned candidate and coverage witness](../product/internal-price-search-product-evidence-contract.md) and [Pricing-owned exact batch](../pricing/internal-search-base-price-evidence-contract.md) under one request deadline, with each transaction completed before entering the next owner.

1. **A — Product.** Obtain bounded complete coverage, current authorized descriptions, eligible tuples and the Product-owned witness. Determine exact price subjects from applicable keyword and attribute matches. Include every subject needed to prove positive or negative Price membership.
2. **B — Pricing.** Read the exact subject set in one coherent Pricing snapshot. Preserve head identity and absence, withdrawal or unresolved state.
3. **C — Product.** Validate the original witness and all applicable current publication and Variant evidence at a coherent Product observation point. Detect new eligible candidates and changed or withdrawn Product evidence. If the original coverage cannot be established, fail closed without retraversal or aggregate reload.
4. **D — Pricing.** Recheck the exact same subject set in a second committed Pricing snapshot. Require agreement for all determinate outcomes used by matching, including exact proven head identities. An assigned replacement with the same money still changes head. Missing becoming assigned, withdrawal, or contradictory needed evidence invalidates the request. An unresolved state cannot be used as evidence of absence or as the sole basis for membership. An empty subject set may omit both Pricing snapshots if C can establish complete Product coverage and no relevant subjects.

Under qualified V8/V21 forward-only head, identity, immutability and provenance invariants, unchanged Pricing observations B and D establish the determinate facts used for matching at C. C supplies the common observation point for Product visibility, coverage and eligibility. This reasoning requires proof of authoritative negative Pricing outcomes and a complete Product witness. There is no atomic cross-owner transaction, guarantee after C or authorization from the cursor. No retries or partial pages on unresolved currentness. The integrated Product reader proves coverage only within A. The Product evidence contract specifies the seven-table mutation coverage and singleton-first lock ordering for a transactional complete-scope witness. A bounded metadata-only C check and an eligible controlled composition are implementation prerequisites. If the token and final authoritative check cannot be qualified within the envelope, retain the blocker and govern the smallest required extension before increasing any limit.

## 4. Cumulative workload and cleanup

Preserve Search v1.1.0: 4 KiB raw query, four candidate windows 25/25/25/26, at most 101 Product candidates retrieved and 100 inspected, 21/22 inspected/retrieved Variants per Product, 2,100/2,200 cumulative inspected/retrieved Variant rows and 2,100 projected Variant tuples per request. Preserve the 50-item and 64 KiB encoded body limits and one 500 ms budget through encoding. Count Product evidence reloads cumulatively. Price observations grant no new Product traversal or projection allowance.

The following are proposed qualification caps, with no claim of measured performance:

| Pricing measure | Cumulative request cap |
| --- | --- |
| Exact subjects and batches | 2,100 distinct exact Product/Variant pairs from Product's eligible tuples, at most two Pricing batches over the same set, and 4,200 subject observations total. Count missing, withdrawn and unresolved outcomes and every D re-observation. |
| Retrieved and inspected evidence | At most one joined evidence row per input pair per batch, including an absence row when applicable. At most 4,200 result rows retrieved and inspected, backed by up to 12,600 matched subject/head/audit rows across both indexed joins. These are evidence-row limits, not a claim about PostgreSQL physical page scans. Validate the plan and deadline separately. Reject oversize before SQL and use keyed uniqueness. No Pricing overflow probe, unbounded SQL fan-out, history scan or per-Variant lookup. Any proposed probe must fit inside the same total and requires contract review. |
| Projection and retained data | At most 1,024 bytes per internal framed Pricing result, including exact pair, closed state, bounded amount and fixed head/provenance identifiers. At most 4,300,800 bytes of cumulative logical Pricing result projection. Retain bounded B evidence and compare D within that envelope, with no growing caches. The limit describes evidence payload, not a measured heap bound. |
| SQL and cleanup | Each owner uses remaining Search time. For Pricing, cap transaction lifetime by remaining time, statement execute by remaining time less the greater of 1 ms or 10% of remaining time, and lock waits by at most half the remaining time. Round down to whole milliseconds and start no SQL if a positive allowance cannot be set. Recompute as needed. Use the existing two no-queue permits and issue cancellation at deadline. Hold permits until transaction, statement, connection and worker termination are confirmed. Unconfirmed cleanup retains capacity and excess admission yields 429. No detached work or retries. |

## 5. Continuation and client behavior

For a Price-bearing request use v3 with canonical unpadded base64url of version byte 3, the existing ASCII public Product anchor and a 32-byte SHA-256 marker. Use the v2 framing rules and hash these fields in order: scope `storefront-product-price-filter-v3`, effective page size, normalized unique sorted term count and terms, canonical Size token or empty, canonical Colour or empty, canonical minimum or empty, canonical maximum or empty, `ZAR`, effective sort, result count and ordered pairs of public Product ID and returned name. A fresh proof is required on every page. An intervening price change that leaves the current matching ordered public set unchanged does not itself require restart across requests. A change within one request that invalidates its common observation point returns 503.

Keep v1 and v2 byte-compatible for Price-free requests. A well-formed wrong-version, wrong-criteria, wrong-result or absent-anchor cursor yields 409 restart. Malformed or unknown-version cursor yields 400. Preserve 429 admission, 500 unexpected failure and 503 evidence, coverage or deadline failure. The hash checks consistency and supplies no confidentiality, authenticity or authorization. Redact complete cursors and all raw Price criteria across request and telemetry surfaces. Preserve no-store and no-referrer. Keep the successful wire shape. Existing source metadata identifies the Product result source and asserts complete current revalidation only after all necessary Pricing evidence also succeeds.

Angular uses labelled minimum and maximum text controls with decimal input hints and explicit ZAR. Keep the input as text, use equivalent exact string validation and compare canonical parts without JavaScript Number conversion. Track draft and applied bounds separately. Apply explicitly, show associated validation messages and focus, provide individual bound removal and clear/reset, and omit currency when neither bound remains. A changed application discards the cursor and supersedes pending requests. Page and restart from applied criteria. Preserve existing loading, empty, unavailable, restart, focus recovery and Product detail navigation. The detail handoff uses only the exact Product ID; any later Variant selection and Cart mutation uses the existing exact Product/Variant and independent purchase authority.

## 6. Acceptance criteria

Use real disposable PostgreSQL for both owner evidence paths, deterministic transaction barriers and independent cleanup observations. Extend the controlled browser composition and preserve existing qualification assertions.

| ID | Required evidence | Trace |
| --- | --- | --- |
| P01 | Minimum-only returns exactly eligible prices at or above the bound. | §2, BSRCH-REQ-013 |
| P02 | Maximum-only returns exactly eligible prices at or below the bound. | §2, BSRCH-REQ-013 |
| P03 | Both inclusive endpoints match, including equal bounds, and just-outside prices do not. | §2, BSRCH-REQ-013 |
| P04 | Large/fractional boundary fixtures compare exactly; trailing-zero forms bind the same criteria. No rounding. | §2, BPRC-REQ-018 |
| P05 | Reject duplicate fields, wrong or standalone currency, reversed range, signs, exponent, malformed text, excess digits and invalid accompanying keyword. | §2, BSRCH-REQ-013 |
| P06 | Price-only requests work on both existing sorts with the unchanged response shape. | §§2/5, BSRCH-REQ-013/017 |
| P07 | Combine keyword, typed Size, Colour and Price conjunctively. Test non-applicability and eligible matches. | §2, BSRCH-REQ-013 |
| P08 | Reject split-Variant and cross-Product joins and ineligible Variant matches. | §§2/3, BSRCH-REQ-013/019 |
| P09 | Confirm missing and withdrawn are non-matches and never use historical fallback. | §3, BPRC-REQ-019 |
| P10 | Unresolved required amount, ownership or provenance, incomplete batch and contradictory output fail closed without a false empty result. | §3, BSRCH-REQ-025 |
| P11 | Replace price between B and D, including same-amount new head, and assign a previously missing price. Disallow stale currentness. | §3, BPRC-REQ-019 |
| P12 | Withdraw between B and D and prove no stale match. Fresh observation excludes it. | §3, BPRC-REQ-019 |
| P13 | Change Product publication, withdraw supporting evidence at the same representation revision, and change Variant eligibility between A and C. Withhold stale evidence. | §3, BSRCH-REQ-025 |
| P14 | Introduce a new eligible candidate between A and C, including before the prior window anchor. Qualify independent Product writers, atomic rollback, change-back, generation exhaustion and singleton-first lock ordering. Prove coverage is invalidated without a second traversal. | §§3/4, BSRCH-REQ-025 |
| P15 | Preserve existing v1/v2 issued cursor bytes and behavior for compatible Price-free requests. | §5, BSRCH-REQ-017 |
| P16 | Issue genuine v3 cursor; verify canonical equivalent bounds continue, changed bounds/currency/criteria or ordered membership reject or restart as specified, and a missing anchor cannot continue. | §§2/5, BSRCH-REQ-017 |
| P17 | Measure all Product/Variant and Pricing caps across every phase, including negative and repeated subject observations, 2,100-subject batches, long histories and oversized NUMERIC values. Verify PostgreSQL plans and buffers without new traversal, reload or history scan. Record which maximum-density requests complete and which safely exhaust the budget. | §4, BSRCH-REQ-025 |
| P18 | Exercise deadline, lock and statement bounds, cancellation and actual PostgreSQL transaction/connection/worker cleanup; hold both permits until confirmed, reject excess with 429, and verify reuse after confirmed termination. | §4, SEARCH-AC-05/11 |
| P19 | Verify accessible labels, keyboard flow, exact range validation, draft/applied state, remove/clear, supersession, paging, restart, privacy and safe diagnostics. | §5, REQ-FCD-011/015/017/024 |
| P20 | Follow the exact Product to its detail and select the exact Variant under existing authority. Verify a later eligibility change cannot be overridden by Search. | §5, BSRCH-REQ-021 |
| P21 | Verify normal runtime and artifact isolation, existing authorization, no synthetic grants in normal artifacts and unchanged Price-free Search behavior. | §§1/5, existing SEARCH-AC-08 |

## 7. Entry decisions

Recorded 2026-12-06. The project founder approved PRICE-D01 through PRICE-D07 in applicable accountable capacities under [Decisions §§16.1–19](../../../.ai/core/DECISIONS.md) and authorized controlled implementation and Price-first integration. PRICE-D08 remains deferred. The starting point is the reviewed PRICE-01 refinement SHA-256 `60b7d97a64f3a79d438b14872e042df410f2a05454c0f74c698b912232867102`. This disposition covers the synchronized Search pair and the Product and Pricing owner evidence contracts. PRICE-02A covers Product evidence, PRICE-02B covers Pricing evidence, and PRICE-02C composes Search. Implementation review, executable acceptance, applicable human and independent review, and operational activation remain separate. Technical review supplies no independent accountable concurrence.

## Revision history

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 1.2.0 | 2026-12-06 | Draft | Proposed additive controlled Price criteria, same-Variant evidence, currentness and executable acceptance. |
| 1.2.1 | 2026-12-06 | Draft | Synchronized resolved Product witness and Pricing head-query design and focused qualification. |
| 1.2.2 | 2026-12-06 | Approved | Recorded attributable founder approval for controlled implementation. Qualification and operational activation remain separate. |
