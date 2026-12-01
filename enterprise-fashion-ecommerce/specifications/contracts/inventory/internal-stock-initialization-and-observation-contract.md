---
title: Internal Stock Initialization and Observation Contract
version: 1.1.0
status: Approved
owner: Inventory
last_updated: 2026-12-02
authoritative: false
---

# Internal Stock Initialization and Observation Contract

## Scope

The founder's actual INV-D01–INV-D14 confirmation dated 2026-12-02, recorded in
DEC-0045 §Controlled Implementation, governs this isolated application boundary.
The confirmation authorizes the bounded controlled implementation, V22 and
corresponding governing synchronization, subject to applicable independent review.
It does not establish retrospective authorization or independent organizational
concurrence. Inventory owns the initialized on-hand fact. Product supplies an exact
coherent Variant association through its [exported evidence contract](../product/internal-variant-evidence-contract.md).
The single eligible logical Stock Location is explicitly identified by the isolated
location provider. The provider confirms its identity and eligibility on each call.
No location default, warehouse or operational registry is established.

## Initialization and authority

The intent contains an operation UUID, exact Product and Variant references,
location, explicitly supplied non-negative whole quantity in the Java long range,
and correlation. Draft and Published are eligible with current authority.
Archived, unknown or unavailable Product evidence cannot initialize Stock.

The trusted authority binds the action, exact intent, and current Product and
location evidence. Initialization and reconciliation are distinct actions.
The decision carries current actor assignment and assurance references and, where
required, fresh eligible approval by a distinct principal bound to that decision.
Stale, revoked, missing, substituted or unresolved evidence cannot authorize a write.
Positive collaborators are test-only. Product and location observations precede the
Inventory transaction. Unknown cross-owner changes before commit remain a limitation.

## Persistence and reconciliation

V22 stores the fact and attributable audit in one immutable Inventory row with
database uniqueness on Variant/location and operation UUID. Exact authorized replay
returns the existing result. Changed intent under the same ID or a different
operation against existing Stock conflicts. Failure rolls back the whole insert.
Uncertain acknowledgement requires separate authorization and an independent
committed-state read for the exact original intent. Reconciliation distinguishes
committed, absent, conflicting, invalid and unavailable outcomes. INVALID
reconciliation for malformed or inconsistent persisted evidence must not establish
commitment or absence. If requisite upstream context or authority cannot be
resolved, reconciliation cannot claim commitment or absence. Operation identity
alone grants no access.

## On-hand observation

Matching Product and eligible location evidence are prerequisites. Archived
associations may be observed. Present Stock carries the exact quantity, including
zero. Confirmed Inventory absence, Product absence, Variant non-association,
location ineligibility, conflicting or inconsistent evidence, and unavailability
carry no quantity. On-hand observation supplies no reservation evidence,
Available-to-Sell, or purchase permission.

## Revision history

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 1.1.0 | 2026-12-02 | Approved | Synchronized with actual founder INV-D01–INV-D14 confirmation; documented INVALID reconciliation for malformed or inconsistent evidence. |
| 1.0.0 | 2026-12-01 | Approved | Recorded the isolated initialization, reconciliation and on-hand observation boundary. |
