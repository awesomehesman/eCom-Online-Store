---
title: Internal Search Base Price Evidence Contract
version: 1.0.0
status: Approved
owner: Pricing
last_updated: 2026-12-06
authoritative: false
---

# Internal Search Base Price Evidence Contract

## Scope and minimum read

This controlled in-process read supports [PRICE-01](../search/controlled-storefront-price-filtering-contract.md). Pricing retains [DEC-0043](../../decisions/DEC-0043-initial-v1-base-price-assignment-policy.md) and BPRC-REQ-018/019 authority. [DEC-0044](../../decisions/DEC-0044-variant-base-price-operational-authorization.md) permits proven synthetic Pricing effects in the controlled composition. This proposal adds no mutation, operational grant or external endpoint.

Accept one bounded list of unique exact canonical Product/Variant pairs from the authorized controlled Search composition. Product remains the source of current subject eligibility. Require one closed result for every input key from a single committed Pricing-owned snapshot. Lookup by indexed Variant key and verify its Product binding. A Variant stored for a different Product yields unresolved evidence, including when an exact-pair join would otherwise hide the mismatch. Reject duplicate or extra input or output keys and incomplete batches. Do not requery Product per subject.

| Outcome | Evidence |
| --- | --- |
| `CURRENT` | Exact pair, exact positive ZAR `Money`, immutable head identity and matching committed Pricing operation identity and action. |
| `MISSING` | Complete authorized lookup confirms no subject head for that Variant. No amount or head identity. |
| `WITHDRAWN` | Exact pair plus immutable withdrawn head identity and matching committed WITHDRAW evidence. Never expose the historical amount as current. |
| `UNRESOLVED` | Wrong ownership, missing or malformed head, unsupported amount envelope, missing or inconsistent provenance, ambiguous evidence, incomplete snapshot, deadline or infrastructure failure. No usable amount or fallback. |

Use a set-based exact lookup of the requested keys in `pricing.base_price_subject`, its referenced head in `base_price_revision`, and the exact audit in `base_price_operation_audit`. Require a canonical operation UUID equal to the head revision, matching Product and Variant, and matching action, kind and predecessor shape. INITIALIZE requires an ASSIGN head without predecessor. REPLACE requires ASSIGN with predecessor. WITHDRAW requires a WITHDRAW head with predecessor. Under V8 the indexed head references an immutable revision in a forward-only, single-successor chain and must be terminal at commit. V21 binds immutable audit to the exact effect inserted and selected in that transaction. Qualify those invariants before relying on head-only reads. Treat unproven legacy heads as unresolved. No separate history scan, latest-wins rule, fallback, cross-schema SQL, new monetary model or second Pricing authority.

`ManageVariantBasePrice.observeCurrent` demonstrates current head and provenance checks, but re-observes Product and reads full history through `PostgresBasePricePersistenceAdapter.load`. Reuse exact subject semantics, `Money`, and V8/V21 provenance. Add only the bounded read and its purpose-limited adapter. The returned value is committed snapshot evidence. It neither proves Customer visibility nor promises continuing freshness or purchase eligibility.

Apply the cumulative request bounds in the Search contract. Canonicalize provider values losslessly for the bounded evidence envelope before transferring them out of Pricing. A value with more than 30 integral digits or scale above 30 after insignificant trailing-zero removal is unresolved if needed. Protect the existing authoritative price and never round or treat it as missing. Do not transfer large stored numerics as unbounded text. Validate finite positive ZAR for `CURRENT`; send only closed evidence fields with no audit actor, grant or diagnostic data. Retain the exact subject and head/outcome across observations for Search comparison. If resource cleanup is unconfirmed, report it explicitly to admission control, including on database failure.

## Set-based read and physical access

Use one parameter-bound ordered input relation with `ordinal, product_ref, variant_ref`. Validate its count, canonical identities, unique exact pairs and absence of a Variant repeated under different Products before SQL. One bounded transaction and one evidence statement per batch. The query shape below describes the joins, not an executable migration:

```sql
FROM requested_subjects q
LEFT JOIN pricing.base_price_subject s ON s.variant_reference = q.variant_ref
LEFT JOIN pricing.base_price_revision r
  ON r.variant_reference = s.variant_reference AND r.revision = s.head_revision
LEFT JOIN pricing.base_price_operation_audit a
  ON a.operation_id = CASE WHEN octet_length(s.head_revision) = 36
                            AND s.head_revision ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
                           THEN CAST(s.head_revision AS uuid) END
```

Project the input ordinal and explicit presence and binding flags. Determine `MISSING` only from absence at the Variant primary key, never from failure of an exact-pair predicate. A present subject with mismatched Product, absent or mismatched head row, or absent/mismatched audit returns `UNRESOLVED`. Check `r.product_reference` and both audit subject references against the exact pair. Verify audit revision, action and predecessor presence against the immutable head as specified above. Only emit canonical bounded identifiers for proven heads. Emit `WITHDRAWN` for a fully proven WITHDRAW head with no amount. Do not cast unvalidated legacy revision text or send it to Search. Validate one result for every ordinal, even for absence, with no extra, duplicate or missing output. Failed or unconfirmed transaction cleanup is carried separately from evidence outcome.

For a proven ASSIGN head, gate transfer in SQL with a conditional numeric projection. Require non-null finite positive ZAR and integer magnitude below `10^30`, with `scale(trim_scale(amount)) <= 30`. Only the passing branch materializes or transfers the exact normalized decimal text. Canonicalize by removing insignificant trailing zeros only. No typmod cast or rounding. Oversize values yield `UNRESOLVED` without sending the numeric text. Evaluating an oversized NUMERIC still consumes database work and is subject to the statement and transaction deadline. Verify actual encoded byte length and parse into exact `Money` within Pricing.

V8 supplies the subject primary key `(variant_reference)`, head composite FK and revision primary key `(variant_reference, revision)`. V21 supplies audit primary key `(operation_id)` and ties the immutable audit to the exact inserted current effect. No secondary index or Pricing migration is required by these joins. Do not add a redundant exact-pair or audit index. Existing keys make bounded probes possible but do not guarantee the planner selects them. Qualify execution plans on realistic cardinalities and long histories. The acceptable path is bounded by the input set, with no history scan or table-wide plan whose work grows independently of the input. If necessary, constrain query shape while retaining the same keys, then requalify. Logical bounds of one result and at most three matched backing rows per input do not bound pages, index levels, dead tuples or work on a large NUMERIC.

## Qualification

Use real PostgreSQL and existing controlled Pricing mutation authority. Exercise missing, exact assigned and withdrawn heads, same-amount replacement with changed head, legacy and mismatched provenance, duplicate and incomplete evidence, lock and cancellation paths. Use minimum, sparse and 2,100-subject batches across two observations. Check exact ordinal accounting, long revision chains, actual PostgreSQL query plans and buffer/row evidence, oversized NUMERIC projection and missing→assigned, replacement and withdrawal between reads. Demonstrate bounded access without history scan or per-Variant Product callback. Exercise shared-deadline exhaustion and verify actual cancellation and transaction/connection cleanup before permit reuse. Exercise all outcomes without disabling schema integrity.

## Controlled adoption

The founder approved PRICE-D01 through PRICE-D07 in applicable accountable capacities on 2026-12-06 and deferred PRICE-D08. The [PRICE-01 adoption record](../search/controlled-storefront-price-filtering-contract.md#7-entry-decisions) defines the exact implementation authority and retained acceptance and activation gates.

## Revision history

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 0.1.0 | 2026-12-06 | Draft | Proposed bounded Pricing-owned head and provenance evidence for controlled Price discovery. |
| 0.1.1 | 2026-12-06 | Draft | Resolved the indexed subject/head/audit read, pre-transfer numeric envelope and focused PostgreSQL qualification. |
| 1.0.0 | 2026-12-06 | Approved | Recorded attributable founder approval for controlled implementation. Qualification and operational activation remain separate. |
