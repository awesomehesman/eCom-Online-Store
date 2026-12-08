---
title: DECISIONS
version: 1.0.135
status: Approved
owner: Architecture
last_updated: 2026-12-08
authoritative: true
review_cycle: Quarterly
---

# Decisions

## 1. Purpose

This document defines how material repository decisions are captured, categorized, reviewed, approved, superseded, and traced. Durable decision records preserve repository memory, reduce repeated debate, make trade-offs and consequences discoverable, support onboarding and auditability, and give humans and AI Agents reliable context beyond pull requests, tickets, comments, or chat history.

This document is the repository-wide index and operating standard for decision-recording discipline. It does not replace the Decision Hierarchy, governing Product or Architecture sources, detailed ADRs, Specifications, Contracts, implementation standards, or delivery tracking.

The terms MUST, MUST NOT, SHOULD, SHOULD NOT, and MAY are normative. MUST and MUST NOT define mandatory requirements; SHOULD and SHOULD NOT define strong defaults whose departure requires documented rationale; MAY defines an allowed option.

## 2. Scope

This standard applies to material decisions concerning:

- Product direction, scope, policy, and capability adoption;
- Architecture, Module boundaries, domain ownership, and technology;
- data ownership, persistence, retention, projections, and migration;
- APIs, Contracts, schemas, compatibility, and breaking changes;
- security architecture, Identity, Authentication, and Authorization;
- testing strategy and repository-wide engineering practices;
- deployment, infrastructure, operations, reliability, and operational Risk;
- External Systems and provider selection or replacement;
- Payment, Inventory, Order, and other high-impact domain behavior;
- AI-assisted development, AI product capabilities, permissions, and authority boundaries; and
- decisions that materially affect cost, reversibility, maintainability, or multiple owners.

This standard governs the recording process. The governing source for each decision's substantive content retains its existing authority.

## 3. Repository Authority

Repository decisions MUST follow the Decision Hierarchy in `AGENTS.md`.

| Governing source | Relationship to decisions |
| --- | --- |
| `AGENTS.md` | Governs repository authority, contributor behavior, process, and the Decision Hierarchy. |
| `GLOSSARY.md` | Governs canonical terminology used in decisions and the index. |
| `VISION.md` | Governs durable long-term strategic direction without creating current Product commitments. |
| `PRODUCT.md` | Governs the current Approved Product model, scope, semantics, policies, and Requirements. |
| `ARCHITECTURE.md` | Governs the approved technical structure, ownership, boundaries, and technology baseline. |
| `SECURITY-STANDARDS.md` | Governs mandatory security requirements and Security Exceptions. |
| `TESTING-STANDARDS.md` | Governs verification requirements and Testing Exceptions. |
| `CODING-STANDARDS.md` | Governs implementation quality and Coding Exceptions. |
| `ENGINEERING-PRINCIPLES.md` | Provides durable engineering decision heuristics within governing constraints. |
| `DOCUMENTATION-STANDARDS.md` | Governs documentation quality, lifecycle, and Documentation Exceptions. |
| `DECISIONS.md` | Governs decision-recording discipline and the repository decision index. |

A decision record MUST NOT override a higher-authority Canonical Document or mandatory requirement. An Accepted decision that changes a governing source MUST update that source through its approved change process. The decision record explains the choice; it does not become a silent substitute for synchronized Product, Architecture, security, testing, coding, or documentation governance.

## 4. Decision Principles

Decision governance follows these principles:

- durable records over ephemeral discussion;
- evidence over preference;
- explicit trade-offs over hidden assumptions;
- ceremony proportional to impact, Risk, cost, and reversibility;
- one authoritative record for each decision;
- an unambiguous current status;
- visible benefits, costs, Risks, and operational consequences;
- traceable supersession rather than rewritten history; and
- records located near the affected ownership and linked from this index.

A decision record SHOULD be concise enough to review while complete enough to explain why the repository chose the approach.

## 5. What Requires a Decision Record

A durable decision record is REQUIRED when a choice materially:

- introduces, replaces, or standardizes a framework, library, platform, runtime, managed service, or major technology;
- establishes or changes an architecture pattern, deployment model, Module boundary, or domain ownership;
- establishes a cross-domain Contract or changes authoritative data ownership;
- introduces a breaking API, Integration Event, Message, database schema, or provider Contract change;
- changes security architecture, a trust boundary, privileged access, cryptography, or key-management architecture;
- selects or materially changes a Payment Provider, Identity Provider, hosting, infrastructure, search, messaging, shipping, notification, analytics, or other provider strategy;
- changes Payment architecture, Inventory consistency, migration strategy, compatibility policy, or recovery behavior;
- creates an irreversible, high-cost, high-Risk, or operationally burdensome choice;
- establishes a new repository-wide or cross-cutting standard;
- establishes an AI authority, tool-permission, data-exposure, provider, or Human Approval Gate boundary; or
- turns an exception or repeated local workaround into an intended repository pattern.

An ADR is REQUIRED for material Architecture Decisions under `AGENTS.md` and `ARCHITECTURE.md`. Other material decisions MUST use the general Decision Record mechanism defined in sections 9 and 10 rather than being labeled as ADRs.

## 6. What Does Not Require a Decision Record

A separate decision record is normally unnecessary for:

- routine refactoring that preserves approved behavior and boundaries;
- formatting or configured style changes;
- local naming choices already governed by standards and `GLOSSARY.md`;
- an obvious defect correction that restores approved behavior;
- implementation details already determined by an Approved Specification, Contract, standard, or ADR;
- small, reversible local choices with no cross-team, cross-domain, Contract, security, data, or operational impact; and
- ordinary application of an established repository pattern.

If a supposedly local choice changes ownership, authority, a public Contract, a mandatory control, or a difficult-to-reverse path, it is material and requires the applicable record.

## 7. Decision Types

The following labels organize decision records and the index:

| Type | Typical concern |
| --- | --- |
| Product Decision | Product scope, policy, market, channel, or capability adoption. |
| Architecture Decision | Structure, ownership, technology, deployment, or cross-domain design. |
| Security Decision | Trust, access, cryptography, security architecture, or control design. |
| Data Decision | Authoritative ownership, schema strategy, retention, projection, or migration. |
| Integration Decision | External System, provider, API, Contract, event, or messaging boundary. |
| Operational Decision | Deployment, reliability, observability, recovery, support, or capacity. |
| Engineering Practice Decision | Repository-wide development, testing, tooling, or delivery practice. |
| AI Governance Decision | AI provider, data, permission, authority, review, or Guardrail boundary. |

These labels are organizational categories for this index. They do not create new canonical glossary concepts or replace the authority of the governing source.

## 8. Decision Status

Each decision record MUST have exactly one current record status:

- **Proposed**: submitted for review and non-authoritative. Proposed content grants no implementation authority. The AGENTS §27.1 standing controlled-development provision may cover isolated evaluation and implementation against a draft assumption where its conditions and effectivity are satisfied.
- **Accepted**: approved by the required authority and current unless superseded or changed through governance.
- **Rejected**: considered and declined; it is not authority.
- **Superseded**: replaced by a later Accepted decision identified by stable reference.

These are decision-record statuses, not YAML document lifecycle states. They MUST NOT be used to invent or alter the Draft and Approved lifecycle governed by `DOCUMENTATION-STANDARDS.md`.

## 9. Decision Identifier

A Decision is the recorded choice defined in `GLOSSARY.md`; a Decision Record is the durable artifact that captures it. An Architecture Decision is a Decision about material Architecture, and its Decision Record is an ADR.

An Architecture Decision MUST use one stable identifier in the repository ADR sequence:

```text
ADR-0001
ADR-0002
```

Every other durable Decision Record MUST use one stable identifier in the general decision sequence:

```text
DEC-0001
DEC-0002
```

`DEC` identifies a general Decision Record; it does not create a new decision type. An ADR is an Architecture Decision Record and is reserved for Architecture Decisions. Identifiers MUST be zero-padded to four digits, unique within their sequence, immutable, and never reused after rejection or supersession. The identifier MUST appear in the filename, title or metadata, index, references, and supersession links.

General Decision Record numbering begins at `DEC-0001`. The next identifier is the lowest positive four-digit `DEC` number not already occupied by an actual governed Decision Record. Examples in governance documentation do not occupy or reserve identifiers. An identifier MUST NOT be reused after its Decision Record has existed, including after rejection or supersession. Renumbering an existing Decision Record is prohibited except through governance to correct an identifier collision.

## 10. Decision Record Location

Architecture Decision Records belong in the verified repository ADR location established by `AGENTS.md`:

```text
specifications/adr/
```

Filenames MUST follow the repository convention:

```text
ADR-0001-concise-kebab-case-title.md
```

General non-Architecture Decision Records belong in the canonical repository location:

```text
specifications/decisions/
```

Their filenames MUST follow this convention:

```text
DEC-####-<descriptive-slug>.md
```

For example, `DEC-0001-example-decision.md` demonstrates filename shape only and does not occupy or reserve `DEC-0001`.

The ADR and DEC namespaces and locations are exclusive: `DEC-####` records MUST NOT be placed in the ADR location, and `ADR-####` records MUST NOT be placed in the general Decision Record location. A general Decision Record does not become an ADR merely because it affects engineering or technology. Architecture Decisions continue to follow ADR governance. Material non-Architecture Product, Engineering Practice, Technology Adoption, operational, or other governed decisions MAY use `DEC-####` where this document requires a durable Decision Record.

Every actual `DEC-####` record MUST be discoverable from `DECISIONS.md` through the governed Decision Index and linked at its canonical repository path. No index entry may reserve an identifier before its actual Decision Record exists.

`DECISIONS.md` is the governance document and index. It MUST NOT absorb the full body of every Decision Record. Domain Specifications, Product sources, and other governing documents MAY link to a Decision Record but MUST NOT create a competing copy of its rationale.

## 11. Minimum Decision Record Structure

Every decision record MUST contain:

- Identifier;
- Title;
- Status;
- Date;
- Owner;
- Context;
- Decision;
- Alternatives Considered;
- Consequences;
- Security Impact where relevant;
- Data Impact where relevant;
- Compatibility and Migration Impact where relevant;
- Operational Impact where relevant;
- References; and
- Supersedes and Superseded By fields where relevant.

Sections that are not applicable SHOULD state that they are not applicable with a concise reason rather than being omitted when omission could hide an unreviewed impact.

## 12. Context Quality

The Context section MUST explain the problem, current state, relevant constraints, why a decision is needed, affected Modules, affected stakeholders or consumers, available evidence, and known uncertainty.

Context MUST distinguish verified facts, assumptions, Requirements, existing Approved decisions, and open questions. It MUST be sufficient for a future reader to understand the decision without reconstructing private discussion.

## 13. Decision Statement

The Decision section MUST state the chosen action explicitly and within a defined boundary. It SHOULD be testable or independently verifiable where applicable and MUST distinguish the current choice from future possibilities.

Vague language, unstated scope, implicit ownership, and claims that every future case is covered are prohibited. A decision MUST identify material conditions or limits when the choice is conditional.

## 14. Alternatives Considered

The record MUST document realistic alternatives that materially informed the choice, including the status quo when it is credible. For each alternative, the record SHOULD explain the relevant trade-offs and why it was not selected.

Rejected options MUST be represented fairly. Authors MUST NOT fabricate alternatives or inflate weak options merely to make the chosen decision appear inevitable.

## 15. Consequences

The Consequences section MUST document material:

- benefits and enabled outcomes;
- costs and maintenance burden;
- Risks and limitations;
- security, privacy, data, and operational effects;
- compatibility and migration implications;
- delivery or support impact; and
- reversibility or exit cost.

Consequences MUST include unfavorable effects when known. Approval is not evidence that trade-offs disappeared.

## 16. Decision Ownership

Every material decision MUST have one accountable owner. The owner MUST:

- maintain the decision record and its references;
- coordinate required reviewers and approvers;
- ensure affected Canonical Documents, Specifications, Contracts, tests, and operational guidance are updated;
- monitor review triggers and known assumptions;
- keep status and supersession links current; and
- coordinate correction when implementation or documentation drifts.

Ownership MAY transfer through an explicit update that preserves history and accountability.

### 16.1 Recorded founder-led internal appointment

**Appointment recorded and effective 2026-11-27.** The appointing authority and appointee are the same individual, identified in the project conversation as the project founder and requester. The attributable source is the founder’s express self-appointment beginning “As project founder, I confirm the proposed founder-led accountable ownership model for the Enterprise Fashion eCommerce project.” This entry identifies the individual by that attributable statement. It establishes no separately verified legal name or specialist credential.

The appointment covers the project’s applicable internal Product, Architecture, Engineering, Security, Platform, Data/Privacy and owning-domain capacities, including Customer and Identity where applicable. Exercise of a capacity remains subject to the authority and competence required by its governing records. A specific decision requires its own attributable disposition in each applicable capacity. Holding several capacities does not supply independent concurrence.

Mandatory independent review, separation of duties, qualified specialist or legal review, licensing and privacy obligations, dependency and dataset admission, operational activation and release gates remain binding. Technical evidence from ChatGPT or Codex supplies no independent human concurrence. Record future delegation or replacement explicitly through the applicable governance process, including scope, effective date and prior appointment history.

## 17. Approval

Approval MUST match the decision's authority and impact:

- Product Decisions require the Product authority defined by `PRODUCT.md` and applicable Product governance.
- Architecture Decisions require Architecture authority and affected owners under `ARCHITECTURE.md`.
- Security Decisions require the security and Architecture authority applicable to the affected control and MUST follow `SECURITY-STANDARDS.md`.
- Data, Integration, and cross-domain decisions require the affected Domain Owners and the governing Architecture or Product authority.
- Operational and Engineering Practice Decisions require the owners of the affected repository, delivery, or operational concern.
- AI Governance Decisions require the capability owner and applicable Security, Architecture, Product, and data authorities.

High-Risk or cross-cutting decisions MAY require multiple approvers. Pull-request approval alone is sufficient only when the required authorities are represented and the approval evidence is durable and discoverable.

One attributable disposition may record multiple internal capacities for a coherent functional increment. Identify each exercised capacity, policy or contract version, scope, conditions and evidence. Record actual human and independent review separately from accountable approval, linking to evidence rather than duplicating it. The same individual’s appointments do not establish independence.

## 18. Decision Review

A decision record SHOULD be reviewed for:

- correctness and alignment with Requirements;
- authority and ownership;
- canonical terminology;
- Product and Architecture consistency;
- security and privacy impact;
- authoritative data ownership and integrity;
- operational impact and supportability;
- API, event, schema, and provider compatibility;
- migration, rollback, recovery, and reversibility; and
- testing and other evidence where relevant.

Review depth MUST be proportional to Risk, cost, blast radius, and difficulty of reversal.

## 19. Decision Effective Date

An Accepted decision is effective on its stated effective date or, when no separate date is given, on its acceptance date. Acceptance authorizes the direction within the decision's authority; it does not claim that implementation, migration, rollout, or operational adoption is complete.

Implementation MUST NOT silently diverge from an Accepted decision. When the decision changes a governing source, that source MUST be synchronized through its approved process before the changed baseline is represented as current. Rollout state SHOULD remain traceable separately from decision status.

A coherent increment may carry its final approvals and synchronized documents with implementation in one PR. State the trigger for effectivity and require any approval that must precede effectivity. Prior approval remains mandatory wherever an effective rule requires it before implementation or use. A Draft contract may guide isolated development under AGENTS §27.1 and must pass its existing approval lifecycle before governed integration.

## 20. Supersession

Superseded records MUST remain in repository history and MUST retain their original context, decision, and consequences. A new decision MUST identify the record it supersedes, and the old record MUST identify the replacement.

The index MUST make the current Accepted decision unambiguous. Authors MUST NOT silently edit historical records to imply that an earlier choice or consequence never existed.

## 21. Rejected Decisions

A Rejected decision MAY be retained when its context and rejection rationale will prevent repeated debate, preserve important evidence, or explain constraints.

The record MUST clearly show Rejected status, reason, date, owner, and relevant context. A Rejected decision is historical information and MUST NOT be treated as authority or implementation approval.

## 22. Reversing a Decision

A material reversal SHOULD create a new decision record that supersedes the earlier record. The new record MUST explain changed conditions, new evidence, why reversal is justified, migration or rollback, and new consequences.

Minor factual corrections MAY update the existing record when they do not change the decision or historical meaning. Material reinterpretation MUST use supersession.

## 23. Decision Expiry and Time-Bounded Decisions

A temporary decision MUST state its expiry date or objective review trigger, owner, exit criteria, and required follow-up. The record MUST explain what happens at expiry and whether the prior baseline resumes, a migration occurs, or a new decision is required.

Temporary decisions MUST NOT silently become permanent. Renewal requires current evidence, review, and explicit approval.

## 24. Decision vs Exception

A Decision selects an approach within existing authority. An exception temporarily waives a specified mandatory Requirement through the formal process owned by the governing standard.

- A Security Exception is governed by `SECURITY-STANDARDS.md`.
- A Testing Exception is governed by `TESTING-STANDARDS.md`.
- A Coding Exception is governed by `CODING-STANDARDS.md`.
- A Documentation Exception is governed by `DOCUMENTATION-STANDARDS.md`.

A decision record MUST NOT be used to bypass, disguise, or make permanent an exception. Where a decision depends on an exception, both records MUST be linked, and the exception's scope and expiry remain controlling.

## 25. Decision vs Requirement

A Requirement defines a needed capability, behavior, quality, outcome, or constraint. A Decision selects an approach within the authority established by applicable Requirements and governing sources.

A decision MUST NOT silently change Approved Product Requirements. When Product scope, semantics, policy, or Requirements change, Product governance MUST update the applicable Product source and trace the decision.

## 26. Decision vs Specification

A Specification defines approved behavior, design detail, constraints, Acceptance Criteria, and implementation-facing expectations for its scope. A decision record explains why a material choice was made.

Specifications MAY reference applicable decisions. An Accepted decision MAY require Specification changes, but it MUST NOT leave an affected Specification contradicting the current governing source.

## 27. Decision vs Architecture

`ARCHITECTURE.md` defines the current canonical Architecture baseline. ADRs are Architecture Decision Records reserved for material Architecture Decisions and their evolution; non-Architecture decisions use the general Decision Record mechanism.

An Accepted ADR that changes the baseline MUST trigger an approved update to `ARCHITECTURE.md` and affected Architecture Specifications, diagrams, tests, and operational guidance. The ADR MUST NOT remain the only location where current Architecture is discoverable.

## 28. Decision vs Vision

`VISION.md` defines durable long-term strategic direction. A Decision selects a current action or approach within current authority.

A future possibility in Vision is not automatically an Approved Product commitment or Accepted decision. Decisions MUST remain within current Product and Architecture governance, and capability adoption requires the applicable approval and source updates.

## 29. Product Decisions

Product Decisions may address scope boundaries, channel commitments, supported markets, business policy, capability adoption, customer or Staff User outcomes, and provider strategy where Product-owned.

They MUST state affected Requirements, actors, policies, success and guardrail considerations, and current-versus-future scope. Product Decisions MUST be governed through `PRODUCT.md` and MUST NOT turn this document or a Decision Record into a Product backlog, roadmap, or issue tracker.

## 30. Architecture Decisions

Architecture Decisions may address a new Module boundary, extraction from the Modular Monolith, persistence technology, messaging pattern, search technology, deployment model, cross-domain Contract, provider abstraction strategy, or another material technical structure.

They MUST be recorded as ADRs and use ADR identifiers. They MUST document ownership, dependency direction, data and transaction boundaries, compatibility, security, operations, cost, migration, and reversibility as applicable. They MUST align with `ARCHITECTURE.md` until an Accepted ADR and synchronized Architecture update change the baseline.

## 31. Security Decisions

Security Decisions may address an Authentication model, privileged-access model, trust boundary, cryptographic or key-management Architecture, security control design, or another material security trade-off.

They MUST align with `SECURITY-STANDARDS.md`, identify affected assets and Principals, assess Risk, document controls and evidence, and preserve default denial and least privilege. A Security Decision MUST NOT substitute for a required Security Exception.

## 32. Data Decisions

Data Decisions may address Source of Truth ownership, schema strategy, retention, deletion, projection, analytics boundaries, migration, history, backup, or recovery.

They MUST identify the authoritative owner, writers, readers, invariants, lifecycle, Sensitive Data, compatibility, integrity controls, and migration implications. Derived views, caches, search indexes, reporting models, and analytics MUST NOT silently become authoritative transactional state.

## 33. API and Contract Decisions

API and Contract Decisions MUST address versioning, schemas, semantic meaning, compatibility, affected producers and consumers, errors, security, migration, and deprecation or removal where applicable.

Breaking changes require explicit approval, a migration path, coordinated rollout, rollback or recovery, and a compatibility window when required. Internal Contracts remain governed even when they are not public.

## 34. Event and Messaging Decisions

Event and messaging decisions MUST distinguish Domain Events from Integration Events and document the asynchronous boundary, producer, consumers, Message schema and version, delivery semantics, retry, duplicate delivery, Idempotent Consumer behavior, ordering assumptions, dead-letter handling, correlation, causation, and the Outbox Pattern where used.

Exactly-once delivery MUST NOT be assumed unless an explicit infrastructure Contract guarantees it. Business effects MUST remain correct under the actual delivery guarantee.

## 35. Payment Decisions

Material Payment decisions MUST use and preserve the distinctions among Payment, Payment Attempt, Payment Provider, Payment Redirect, Payment Authorization, Capture, Void, Payment Transaction, Refund, Refund Transaction, Chargeback, Settlement, and Idempotency Key.

The record MUST address:

- validated authoritative Payment Provider evidence;
- idempotency, replay safety, and duplicate-notification handling;
- prevention of unintended duplicate financial effects;
- reconciliation and traceability;
- PCI scope and Sensitive Data impact;
- operational support, monitoring, and Audit Records; and
- rollback, recovery, or compensating action.

A Payment Redirect or client-reported Payment success MUST NOT be treated as payment proof. Authoritative Payment state requires validated Payment Provider evidence.

## 36. Inventory Decisions

Material Inventory decisions MUST use Inventory, Stock, Stock Reservation, Available-to-Sell, Stock Adjustment, and Stock Movement consistently.

The record MUST document authoritative ownership, invariants, concurrency, overselling protection, Stock Reservation semantics, data integrity, idempotency, rollback or recovery, and migration impact. Client state, projections, search, reporting, and analytics MUST NOT become authoritative Inventory truth.

## 37. Identity and Authorization Decisions

Identity and Authorization decisions MUST use Identity, Principal, Authentication, Authorization, Role, Permission, Claims, Scope, Session, Access Token, Refresh Token, MFA, and Identity Provider consistently.

The record MUST document trust boundaries, authority, privilege, default denial, token or Session impact as applicable, revocation, migration, operational recovery, and required security review. Protocol-dependent fields and semantics MUST be stated as applicable rather than assumed universal.

## 38. Provider Decisions

Provider decisions include Payment Provider, Identity Provider, shipping, email, analytics, cloud, platform, storage, search, notification, and other External System choices.

They MUST document selection criteria, provider Contract, lock-in, failure model, rate or capacity constraints, operational dependence, data and privacy impact, security, cost, observability, support, migration, replacement, and exit strategy. Provider-specific models MUST remain at the appropriate Adapter or infrastructure boundary.

## 39. Build vs Buy Decisions

Build-versus-buy decisions MUST consider business differentiation, security, reliability, maintenance, cost, vendor Risk, lock-in, operational burden, team capability, migration, and time-to-value.

Commodity infrastructure SHOULD use suitable managed or established capabilities when they meet the Requirement. Custom implementation requires evidence that its value and control justify its lifecycle cost and Risk.

## 40. Technology Adoption Decisions

Before adopting a framework, library, platform, service, or tool, the decision MUST assess:

- the unmet need and existing repository capability;
- maturity, maintenance, support, security history, and provenance;
- licensing and ecosystem health;
- team skill and onboarding impact;
- integration, migration, and replacement cost;
- provider or technology lock-in;
- testing and compatibility;
- operational impact, observability, and support; and
- total lifecycle cost.

Trend, novelty, or contributor preference alone is insufficient evidence.

## 41. AI Decisions

AI decisions may concern AI-assisted development, Product AI capability, provider or model choice, tool permissions, data exposure, retrieval, Guardrails, Human Approval Gates, model-output authority, fallback, evaluation, monitoring, and auditability.

They MUST comply with `AGENTS.md` and `SECURITY-STANDARDS.md`. AI tool and production permissions MUST be least-privilege and bounded to approved data, tools, actions, and Environments. High-impact actions MUST use a Human Approval Gate unless an approved deterministic policy explicitly governs safe automation. AI MUST NOT gain authority, production access, permission to expose Sensitive Data, or permission to mutate high-impact state merely because a Decision Record exists. Authorization and domain enforcement MUST remain outside the model.

## 42. Migration Decisions

A material migration decision MUST document:

- current and target states;
- scope, owner, phases, and dependencies;
- API, event, schema, data, and deployment compatibility;
- data migration, backfill, or reconciliation;
- rollout and rollback or forward-fix strategy;
- verification and acceptance evidence;
- monitoring and operational support; and
- failure handling and stop conditions.

Migration sequencing SHOULD preserve a supported mixed-version window where required.

## 43. Breaking-Change Decisions

A breaking-change decision MUST explicitly identify affected consumers, owners, Contracts, versions, migration path, rollout order, rollback or recovery, communication, deprecation, and the compatibility window where applicable.

The record MUST explain why compatible evolution is insufficient and how unsupported versions or behavior will be retired safely.

## 44. Performance Decisions

Performance decisions SHOULD be evidence-driven. The record SHOULD document the measured bottleneck, workload, baseline, Environment, expected benefit, trade-offs, validation method, and effect on correctness, security, cost, and maintainability.

Targets MUST come from an Approved Requirement, SLO, capacity model, or measured baseline. A decision MUST NOT invent arbitrary latency, throughput, availability, or resource targets.

## 45. Reliability Decisions

Reliability decisions MUST document the failure mode, business impact, timeout, retry safety, idempotency, duplicate handling, reconciliation, recovery, observability, operational owner, and testing approach as applicable.

Unknown outcomes MUST remain visible until resolved. Reliability mechanisms MUST NOT create duplicate Payment, Inventory, Order, Identity, or external-communication effects.

## 46. Operational Decisions

Operational decisions may address deployment, rollback, runbooks, incident response, support, monitoring, alerting, capacity, backups, recovery, maintenance windows, or controlled production access.

They MUST identify the operational owner, affected Environments, permissions, failure modes, safe procedures, verification, rollback or recovery, escalation, evidence retention, and Customer or business impact where applicable.

## 47. Decision Evidence

Evidence MAY include metrics, Logs, Traces, incident history, tests, prototypes, benchmarks, cost analysis, provider documentation, user research, threat models, operational data, or migration rehearsals.

Evidence MUST be relevant, attributable, and represented accurately. Decision authors MUST distinguish measured results from forecasts and assumptions. A record MUST NOT require evidence that cannot reasonably exist before the decision, but it SHOULD define how material uncertainty will be validated after acceptance.

## 48. Decision Traceability

Material decisions SHOULD link, where relevant, to:

- Requirement and Acceptance Criterion;
- Specification;
- related Decision Record, including an ADR where applicable;
- Contract;
- implementation and migration;
- tests and Pipeline evidence;
- release or rollout record;
- incident or operational evidence; and
- superseding or superseded decision.

Traceability MUST be durable without creating bureaucracy for trivial implementation choices.

## 49. Decision Index

This table indexes real durable decision records. No entry may be added until its record exists at the linked repository path.

The ID column uses the applicable `ADR-XXXX` or `DEC-XXXX` identifier defined in section 9 and does not imply that every indexed record is an Architecture Decision Record.

| ID | Title | Type | Status | Owner | Date | Supersedes | Record |
| --- | --- | --- | --- | --- | --- | --- | --- |
| ADR-0001 | Backend Specification Roadmap | Architecture Decision | Accepted | Architecture | 2026-09-10 | — | [`ADR-0001-backend-specification-roadmap.md`](../../specifications/adr/ADR-0001-backend-specification-roadmap.md) |
| ADR-0002 | Identity and Access Backend Specification Selection | Architecture Decision | Accepted | Architecture | 2026-09-16 | — | [ADR-0002-identity-access-backend-specification.md](../../specifications/adr/ADR-0002-identity-access-backend-specification.md) |
| ADR-0003 | Customer and Account Backend Specification Selection | Architecture Decision | Accepted | Architecture | 2026-09-17 | — | [ADR-0003-customer-account-backend-specification.md](../../specifications/adr/ADR-0003-customer-account-backend-specification.md) |
| ADR-0004 | Product Catalogue Backend Specification Selection | Architecture Decision | Accepted | Architecture | 2026-09-17 | — | [ADR-0004-catalogue-backend-specification.md](../../specifications/adr/ADR-0004-catalogue-backend-specification.md) |
| ADR-0005 | Inventory Backend Specification Selection | Architecture Decision | Accepted | Architecture | 2026-09-17 | — | [ADR-0005-post-product-backend-specification.md](../../specifications/adr/ADR-0005-post-product-backend-specification.md) |
| ADR-0006 | Pricing Backend Specification Selection | Architecture Decision | Accepted | Architecture | 2026-09-17 | — | [ADR-0006-post-inventory-backend-specification.md](../../specifications/adr/ADR-0006-post-inventory-backend-specification.md) |
| ADR-0007 | Cart Backend Specification Selection | Architecture Decision | Accepted | Architecture | 2026-09-17 | — | [ADR-0007-post-pricing-backend-specification.md](../../specifications/adr/ADR-0007-post-pricing-backend-specification.md) |
| ADR-0008 | Post-Cart Backend Specification Selection | Architecture Decision | Accepted | Architecture | 2026-09-19 | — | [ADR-0008-post-cart-backend-specification.md](../../specifications/adr/ADR-0008-post-cart-backend-specification.md) |
| ADR-0009 | Post-Category Backend Specification Selection | Architecture Decision | Accepted | Architecture | 2026-09-19 | — | [ADR-0009-post-category-backend-specification.md](../../specifications/adr/ADR-0009-post-category-backend-specification.md) |
| ADR-0010 | Post-Search Backend Specification | Architecture Decision | Accepted | Architecture | 2026-09-19 | — | [ADR-0010-post-search-backend-specification.md](../../specifications/adr/ADR-0010-post-search-backend-specification.md) |
| ADR-0011 | Post-Checkout Backend Specification | Architecture Decision | Accepted | Architecture | 2026-09-19 | — | [ADR-0011-post-checkout-backend-specification.md](../../specifications/adr/ADR-0011-post-checkout-backend-specification.md) |
| ADR-0012 | Post-Order Backend Specification | Architecture Decision | Accepted | Architecture | 2026-09-21 | — | [ADR-0012-post-order-backend-specification.md](../../specifications/adr/ADR-0012-post-order-backend-specification.md) |
| ADR-0013 | Post-Shipping Backend Specification | Architecture Decision | Accepted | Architecture | 2026-09-21 | — | [ADR-0013-post-shipping-backend-specification.md](../../specifications/adr/ADR-0013-post-shipping-backend-specification.md) |
| ADR-0014 | Post-Payment Backend Specification | Architecture Decision | Accepted | Architecture | 2026-09-23 | — | [ADR-0014-post-payment-backend-specification.md](../../specifications/adr/ADR-0014-post-payment-backend-specification.md) |
| ADR-0015 | Post-Return Backend Specification | Architecture Decision | Accepted | Architecture | 2026-09-23 | — | [ADR-0015-post-return-backend-specification.md](../../specifications/adr/ADR-0015-post-return-backend-specification.md) |
| ADR-0016 | Post-CMS Backend Specification | Architecture Decision | Accepted | Architecture | 2026-09-23 | — | [ADR-0016-post-cms-backend-specification.md](../../specifications/adr/ADR-0016-post-cms-backend-specification.md) |
| ADR-0017 | PostgreSQL Schema Strategy | Architecture Decision | Accepted | Architecture | 2026-09-25 | — | [ADR-0017-postgresql-schema-strategy.md](../../specifications/adr/ADR-0017-postgresql-schema-strategy.md) |
| ADR-0018 | Persistence Technology | Architecture Decision | Accepted | Architecture | 2026-09-25 | — | [ADR-0018-persistence-technology.md](../../specifications/adr/ADR-0018-persistence-technology.md) |
| ADR-0019 | Authentication Session and Token Strategy | Architecture Decision | Accepted | Architecture | 2026-09-28 | — | [ADR-0019-authentication-session-token-strategy.md](../../specifications/adr/ADR-0019-authentication-session-token-strategy.md) |
| ADR-0020 | Identity Session Store Strategy | Architecture Decision | Accepted | Architecture | 2026-09-28 | — | [ADR-0020-identity-session-store-strategy.md](../../specifications/adr/ADR-0020-identity-session-store-strategy.md) |
| ADR-0021 | Customer Authentication Authority Strategy | Architecture Decision | Accepted | Architecture | 2026-09-29 | — | [ADR-0021-customer-authentication-authority-strategy.md](../../specifications/adr/ADR-0021-customer-authentication-authority-strategy.md) |
| ADR-0022 | Initial Identity–Customer/Account Association Strategy | Architecture Decision | Accepted | Architecture | 2026-09-30 | — | [ADR-0022-identity-customer-account-association-strategy.md](../../specifications/adr/ADR-0022-identity-customer-account-association-strategy.md) |
| ADR-0023 | Staff Authentication Authority and Mechanism | Architecture Decision | Accepted | Architecture | 2026-11-10 | — | [ADR-0023-staff-authentication-authority-and-mechanism.md](../../specifications/adr/ADR-0023-staff-authentication-authority-and-mechanism.md) |
| DEC-0001 | Backend Build Tool and Dependency Management Baseline | Engineering Practice Decision / Technology Adoption Decision | Accepted | Engineering | 2026-09-25 | — | [DEC-0001-backend-build-tool-dependency-management.md](../../specifications/decisions/DEC-0001-backend-build-tool-dependency-management.md) |
| DEC-0002 | PostgreSQL Release Baseline | Engineering Practice Decision / Technology Adoption Decision | Accepted | Engineering | 2026-09-25 | — | [DEC-0002-postgresql-release-baseline.md](../../specifications/decisions/DEC-0002-postgresql-release-baseline.md) |
| DEC-0003 | Initial Local Customer Credential Mechanism | Security Decision | Accepted | Identity | 2026-09-29 | — | [DEC-0003-initial-local-customer-credential-mechanism.md](../../specifications/decisions/DEC-0003-initial-local-customer-credential-mechanism.md) |
| DEC-0004 | Customer Login Identifier Semantics | Product Decision / Security Decision | Accepted | Identity | 2026-09-29 | — | [DEC-0004-customer-login-identifier-semantics.md](../../specifications/decisions/DEC-0004-customer-login-identifier-semantics.md) |
| DEC-0005 | Customer Login Email Comparison, Uniqueness, and Lifecycle Semantics | Product Decision / Security Decision / Data Decision | Accepted | Identity | 2026-09-29 | — | [DEC-0005-customer-login-email-comparison-uniqueness-lifecycle-semantics.md](../../specifications/decisions/DEC-0005-customer-login-email-comparison-uniqueness-lifecycle-semantics.md) |
| DEC-0006 | Customer Password Hashing and Verification Strategy | Security Decision | Accepted | Identity | 2026-09-30 | — | [DEC-0006-customer-password-hashing-verification-strategy.md](../../specifications/decisions/DEC-0006-customer-password-hashing-verification-strategy.md) |
| DEC-0007 | Initial Customer Password Policy | Product Decision / Security Decision | Accepted | Identity | 2026-09-30 | — | [DEC-0007-initial-customer-password-policy.md](../../specifications/decisions/DEC-0007-initial-customer-password-policy.md) |
| DEC-0008 | Initial Customer Email Verification Policy | Product Decision / Security Decision | Accepted | Product | 2026-09-30 | — | [DEC-0008-initial-customer-email-verification-policy.md](../../specifications/decisions/DEC-0008-initial-customer-email-verification-policy.md) |
| DEC-0009 | Customer Login IDNA2008 Implementation Strategy | Security Decision | Proposed | Identity | 2026-10-06 | — | [DEC-0009-customer-login-idna2008-implementation-strategy.md](../../specifications/decisions/DEC-0009-customer-login-idna2008-implementation-strategy.md) |
| DEC-0010 | Customer Password Blocklist Strategy | Security Decision | Proposed | Identity | 2026-10-07 | — | [DEC-0010-customer-password-blocklist-strategy.md](../../specifications/decisions/DEC-0010-customer-password-blocklist-strategy.md) |
| DEC-0011 | Initial Customer Email Verification Mechanism | Security Decision | Proposed | Identity | 2026-10-09 | — | [DEC-0011-initial-customer-email-verification-mechanism.md](../../specifications/decisions/DEC-0011-initial-customer-email-verification-mechanism.md) |
| DEC-0012 | Administrative Role and Permission Matrix | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0012-administrative-role-permission-matrix.md](../../specifications/decisions/DEC-0012-administrative-role-permission-matrix.md) |
| DEC-0013 | Guest Checkout and Account Requirements | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0013-guest-checkout-account-requirement.md](../../specifications/decisions/DEC-0013-guest-checkout-account-requirement.md) |
| DEC-0014 | Order Cancellation Eligibility and Cutoff Policy | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0014-order-cancellation-eligibility-cutoff-policy.md](../../specifications/decisions/DEC-0014-order-cancellation-eligibility-cutoff-policy.md) |
| DEC-0015 | Stock Reservation Duration Policy | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0015-stock-reservation-duration-policy.md](../../specifications/decisions/DEC-0015-stock-reservation-duration-policy.md) |
| DEC-0016 | Returns, Exchanges, and Refund Policy | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0016-returns-exchanges-refund-policy.md](../../specifications/decisions/DEC-0016-returns-exchanges-refund-policy.md) |
| DEC-0017 | Voucher and Promotion Stacking Policy | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0017-voucher-promotion-stacking-policy.md](../../specifications/decisions/DEC-0017-voucher-promotion-stacking-policy.md) |
| DEC-0018 | Initial Catalogue Taxonomy Policy | Product Decision | Accepted | Product | 2026-12-08 | — | [DEC-0018-initial-catalogue-taxonomy-policy.md](../../specifications/decisions/DEC-0018-initial-catalogue-taxonomy-policy.md) |
| DEC-0019 | Product Variant and Attribute Standards | Product Decision | Accepted | Product | 2026-10-29 | — | [DEC-0019-product-variant-attribute-standards.md](../../specifications/decisions/DEC-0019-product-variant-attribute-standards.md) |
| DEC-0020 | CMS Content Approval and Scheduling Policy | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0020-cms-content-approval-scheduling-policy.md](../../specifications/decisions/DEC-0020-cms-content-approval-scheduling-policy.md) |
| DEC-0021 | Stock Availability Messaging Policy | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0021-stock-availability-messaging-policy.md](../../specifications/decisions/DEC-0021-stock-availability-messaging-policy.md) |
| DEC-0022 | Reporting and Exports Policy | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0022-reporting-exports-policy.md](../../specifications/decisions/DEC-0022-reporting-exports-policy.md) |
| DEC-0023 | Wishlist Behaviour for Guest and Registered Customers | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0023-wishlist-behaviour-policy.md](../../specifications/decisions/DEC-0023-wishlist-behaviour-policy.md) |
| DEC-0024 | Back-order and Pre-order Support Policy | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0024-back-order-pre-order-support-policy.md](../../specifications/decisions/DEC-0024-back-order-pre-order-support-policy.md) |
| DEC-0025 | Marketing Consent and Communication Preferences Policy | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0025-marketing-consent-communication-preferences-policy.md](../../specifications/decisions/DEC-0025-marketing-consent-communication-preferences-policy.md) |
| DEC-0026 | Customer-Support Channels and Service Expectations Policy | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0026-customer-support-channels-service-expectations-policy.md](../../specifications/decisions/DEC-0026-customer-support-channels-service-expectations-policy.md) |
| DEC-0027 | Production Customer-Service and Operational Escalation Process | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0027-production-customer-service-operational-escalation-process.md](../../specifications/decisions/DEC-0027-production-customer-service-operational-escalation-process.md) |
| DEC-0028 | Initial Payment Methods and Provider Policy | Product Decision | Proposed | Product | 2026-10-13 | — | [DEC-0028-initial-payment-methods-provider-policy.md](../../specifications/decisions/DEC-0028-initial-payment-methods-provider-policy.md) |
| DEC-0029 | Initial Shipping Policy and Delivery Expectations | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0029-initial-shipping-policy-delivery-expectations.md](../../specifications/decisions/DEC-0029-initial-shipping-policy-delivery-expectations.md) |
| DEC-0030 | Free-Delivery Threshold and Promotional Treatment Policy | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0030-free-delivery-threshold-promotional-treatment-policy.md](../../specifications/decisions/DEC-0030-free-delivery-threshold-promotional-treatment-policy.md) |
| DEC-0031 | Initial Tax Display and Invoice Requirements Policy | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0031-initial-tax-display-invoice-requirements-policy.md](../../specifications/decisions/DEC-0031-initial-tax-display-invoice-requirements-policy.md) |
| DEC-0032 | Product-Review Support Policy | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0032-product-review-support-policy.md](../../specifications/decisions/DEC-0032-product-review-support-policy.md) |
| DEC-0033 | Initial Analytics Provider and Event Taxonomy | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0033-initial-analytics-provider-event-taxonomy.md](../../specifications/decisions/DEC-0033-initial-analytics-provider-event-taxonomy.md) |
| DEC-0034 | Final Brand Name and Visual Identity | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0034-final-brand-name-visual-identity.md](../../specifications/decisions/DEC-0034-final-brand-name-visual-identity.md) |
| DEC-0035 | South African Tax, Invoice and Credit Note Policy | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0035-south-african-tax-invoice-credit-note-policy.md](../../specifications/decisions/DEC-0035-south-african-tax-invoice-credit-note-policy.md) |
| DEC-0036 | Fraud Screening and Manual Review Policy | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0036-fraud-screening-manual-review-policy.md](../../specifications/decisions/DEC-0036-fraud-screening-manual-review-policy.md) |
| DEC-0037 | Product Data Import, Export and Migration Requirements | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0037-product-data-import-export-migration-requirements.md](../../specifications/decisions/DEC-0037-product-data-import-export-migration-requirements.md) |
| DEC-0038 | Customer Data Requests and Account Closure Policy | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0038-customer-data-requests-account-closure-policy.md](../../specifications/decisions/DEC-0038-customer-data-requests-account-closure-policy.md) |
| DEC-0039 | Gift Cards, Store Credit and Promotional Credit Policy | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0039-gift-cards-store-credit-promotional-credit-policy.md](../../specifications/decisions/DEC-0039-gift-cards-store-credit-promotional-credit-policy.md) |
| DEC-0040 | Product Launch Date, Release Scope and Post-Launch Support Window | Product Decision | Proposed | Product | 2026-10-14 | — | [DEC-0040-product-launch-date-release-scope-post-launch-support-window.md](../../specifications/decisions/DEC-0040-product-launch-date-release-scope-post-launch-support-window.md) |
| DEC-0041 | Post-Expiry OpenPGP Artifact Signature Disposition | Security Decision | Proposed | Security | 2026-10-16 | N/A | [DEC-0041-post-expiry-openpgp-artifact-signature-disposition.md](../../specifications/decisions/DEC-0041-post-expiry-openpgp-artifact-signature-disposition.md) |
| DEC-0042 | Product Publication Acceptance and Visibility | Product Decision / Security Decision | Proposed | Product | 2026-10-30 | N/A | [DEC-0042-product-publication-acceptance-and-visibility.md](../../specifications/decisions/DEC-0042-product-publication-acceptance-and-visibility.md) |
| DEC-0043 | Initial V1 Base-Price Assignment Policy | Product Decision | Accepted | Product | 2026-11-03 | N/A | [DEC-0043-initial-v1-base-price-assignment-policy.md](../../specifications/decisions/DEC-0043-initial-v1-base-price-assignment-policy.md) |
| DEC-0044 | Variant Base-Price Operational Authorization | Product Decision / Security Decision | Proposed | Product | 2026-11-04 | N/A | [DEC-0044-variant-base-price-operational-authorization.md](../../specifications/decisions/DEC-0044-variant-base-price-operational-authorization.md) |
| DEC-0045 | Initial Stock Representation and Initialization Policy | Inventory Business / Technical Decision | Accepted | Inventory | 2026-11-04 | N/A | [DEC-0045-initial-stock-representation-initialization-policy.md](../../specifications/decisions/DEC-0045-initial-stock-representation-initialization-policy.md) |
| DEC-0048 | Customer Login Email Canonicalization Profile | Product Decision / Security Decision / Data Decision | Proposed | Identity | 2026-11-26 | N/A | [DEC-0048-customer-login-email-canonicalization-profile.md](../../specifications/decisions/DEC-0048-customer-login-email-canonicalization-profile.md) |
| DEC-0050 | Lean Controlled Development and Integration | Engineering Practice Decision | Accepted | Engineering | 2026-12-07 | — | [DEC-0050](../../specifications/decisions/DEC-0050-lean-controlled-development-and-integration.md) |

The index contains only verified decision records that exist at their linked repository paths.

DEC-0045 v1.0.0 is Accepted and authoritative within its bounded initial Stock
representation and initialization policy scope, following explicit overall acceptance
by the project owner on 2026-11-06. This overall decision is separate from the seven
completed accountable dispositions: Inventory business IBD-01–IBD-08, Inventory technical
ITD-01–ITD-08, Architecture AOC-01–AOC-06, Product POC-01–POC-06, Security SOC-01–SOC-06,
Identity IOC-01–IOC-08 and Administration AOC-ADM-01–AOC-ADM-08. All binding conditions
remain applicable. The bounded ARD-01–ARD-05, PRD-01–PRD-06, SAD-01–SAD-06, IAD-01–IAD-08
and AAD-01–AAD-08 assessments remain distinct from accountable approvals and overall
acceptance; no independent verification is inferred. Accepted policy establishes one
governed logical Stock Location initially, non-negative whole-unit recorded on-hand Stock,
Java `long` as the initial technical representation, explicit Inventory-owned initialization
and unknown Stock distinct from confirmed zero. Product retains Product/Variant identity,
membership, lifecycle and representation-revision authority; Inventory retains Stock
identity, quantity, mutation and history authority. Identity, Security and Administration
retain their respective evidence, control and coordination boundaries. Product association
evidence grants no Stock mutation authority, continuous freshness, permanent membership
or atomic Product/Inventory consistency. DEC-0045 v1.1.0 records the founder's actual
INV-D01–INV-D14 confirmation dated 2026-12-02 authorizing the controlled implementation,
V22 and internal initialization, observation and reconciliation, subject to independent
review. The confirmation was obtained after implementation preparation; it does not
establish retrospective authorization or independent organizational concurrence.
Operational location registration and lifecycle, live actor eligibility,
Staff mappings, cross-domain operational contracts, production seeding and activation
remain gated. No separate ADR is required for this bounded representation policy.
Material Architecture changes remain subject to ADR governance. DEC-0015, DEC-0024
and DEC-0042 remain Proposed.

DEC-0042 0.10.0 remains Proposed and non-authoritative. It records the founder’s internal
PUB-D01–PUB-D27 dispositions dated 2026-11-30 and conditional authorization for an
isolated Product-owned evidence producer and observer, real PostgreSQL verification and
isolated positive HTTP acceptance. Effective governing synchronization and applicable
concurrence remain prerequisites. DEC-0012 remains Proposed, production remains fail-closed,
and operational activation is not authorized.

DEC-0044 0.3.0 remains Proposed and non-authoritative. The Product/business owner approved A2, B1, C1 and D1 on 2026-11-04 in that capacity only. Security, Identity, Administration, Pricing and Engineering/Architecture dispositions, concrete Staff mappings through DEC-0012 governance, authorization outcome Contracts and audit guarantees remain pending; no operational Pricing write authority is granted. DEC-0012 remains Proposed and DEC-0043 remains Accepted. The founder authorized isolated implementation under PRC-D01–PRC-D12 on 2026-12-01. PRC-D03 is amended to require an existing assigned head and defer replacement of a withdrawn head. Operational assignments, independent review and activation remain gated.

DEC-0043 1.0.0 is Accepted and authoritative within its bounded commercial scope, following explicit Product/business-owner acceptance without amendments on 2026-11-03, effective the same day. PRODUCT.md and the Pricing domain/backend specifications are synchronized with Variant-level positive ZAR base pricing, single-current assignment, no Product fallback, immediate committed applicability and revision-preserving replacement/withdrawal. Product identity, Order history and unresolved tax, promotion, authorization and implementation boundaries remain preserved; acceptance is not operational authorization or release readiness.

DEC-0009 0.8.0 remains a Proposed, Identity-owned Security Decision with `Authoritative: false`. Its single 0.7.0 native feasibility/admission-readiness evaluation is complete and its authorization consumed/exhausted, with **B. FEASIBILITY OR ADMISSION-READINESS BASIS NOT DEMONSTRATED** recorded in the [durable evidence](../../specifications/decisions/evidence/DEC-0009/native-idna2008-feasibility-evaluation-2026-10-06.md). The evaluated GNU Libidn2 2.3.8 public API arrangement MUST NOT be selected from the current evidence; this is candidate-specific, not universal native infeasibility. The 0.3.0 and 0.5.0 authorizations remain exhausted and direct ICU internal Punycode remains removed from the current candidate path. No new evaluation is authorized; further candidate evaluation or a materially different strategy requires fresh explicit governance authorization. This synchronization selects no technology, admits no dependency/native artifact and grants no DEC acceptance, Architecture approval/change or implementation authority. Separate DEC-0001 and applicable Architecture/ADR gates remain required.

The historical DEC-0010 0.3.0 disposition recorded a Proposed, Identity-owned Security Decision with `Authoritative: false`. Its single 0.2.0 evaluation completed with **C — STOPPED / INCONCLUSIVE**, recorded in the [durable evidence](../../specifications/decisions/evidence/DEC-0010/bounded-password-blocklist-strategy-evaluation.md), and its authorization is **CONSUMED / EXHAUSTED**. DEC-0010 is **DEFERRED PENDING MATERIALLY NEW EVIDENCE**. Neither investigated arrangement is selected, accepted, universally rejected or demonstrated compliant; technical infeasibility is not established. Unused capacity grants no reusable authority. No retry, continuation, second evaluation, candidate substitution or material expansion is authorized; materially new evidence permits governance consideration only, and future evaluation requires fresh explicit authorization. DEC-0007 remains authoritative; dependency admission, applicable Architecture/ADR, provider/integration, privacy/legal/licensing and operational gates remain separate. No strategy or dependency is selected/admitted, and implementation remains unauthorized at the unresolved blocklist-policy acceptance boundary.

The historical DEC-0011 0.5.0 disposition recorded a Proposed/deferred, Identity-owned Security Decision with `Authoritative: false`. Its single 0.2.0 bounded documentation/static-evidence evaluation reached **A — EVIDENCE SUFFICIENT FOR LATER SELECTION REVIEW**, recorded in the [durable evidence](../../specifications/decisions/evidence/DEC-0011/bounded-verification-mechanism-evaluation.md); that authorization remains **CONSUMED / EXHAUSTED**. The later read-only selection review reached **C — NO DEFENSIBLE MECHANISM SELECTION FROM CURRENT EVIDENCE** because no repository-specific discriminator distinguished the plausible code and link/token categories. The single 0.4.0 comparative evaluation then completed with **C — NO REPOSITORY-SPECIFIC DISCRIMINATOR DEMONSTRATED**, recorded in the [durable comparative evidence](../../specifications/decisions/evidence/DEC-0011/bounded-comparative-mechanism-evaluation.md); its authorization is separately **CONSUMED / EXHAUSTED**. The earlier Outcome A remains valid as a reviewability finding and is consistent with both later Outcome C conclusions. Candidate A, Candidate B and any hybrid remain unselected because current canonical authority provides no defensible repository-specific discriminator. No further evaluation, mechanism selection, production security envelope, provider, dependency, Architecture choice, Contract, DEC acceptance, prototype or implementation authority is created. Future selection requires fresh attributable governance basis and required Security and applicable Architecture review; applicable ADR, DEC-0001, provider/integration and Contract gates remain separate. DEC-0008 and Approved IEVE remain in force; the current-email source still lacks a production population issuer and is not verification evidence. DEC-0009 and DEC-0010 remain unresolved/deferred with exhausted prior authorizations; Registration and Login implementation eligibility is not established.

DEC-0048 v0.2.1, DEC-0010 v0.6.0 and DEC-0011 v0.7.0 remain Proposed and non-authoritative. The [PRODUCT-02B evidence](../../specifications/decisions/evidence/DEC-0048/product-02b-registration-mechanism-qualification.md) records the consumed founder-authorized corrective and browser runs, their limits and the subsequent accountable DISP-01 through DISP-12 response. The bounded DEC-0010 BL-03 authorization and owner-local Customer/Account persistence under DISP-07 and DISP-09 were integrated through PR #332. DISP-01 confirms the qualified profile internally subject to applicable concurrence and lawful synchronization. Specialist concurrence, mechanism acceptance, dependency and dataset admission, cross-owner producer contract changes and public activation remain gated. DEC-0005 remains effective and DEC-0009 remains Proposed. The subsequent M3B dispositions authorize the isolated REG-01 and matching REG-12 slice upon integration of the scoped registration Contract and CRIO amendments. The effective HTTP behavior remains unchanged.

DEC-0012 0.1.0 remains a Proposed, Product-owned decision on the unresolved administrative role and permission matrix, with no policy option or matrix selected. Mandatory RBAC and contextual Authorization remain in force; Identity and owning-Domain authority remain unchanged. Product, Administration, Identity, Security, and affected Domain review is required before acceptance. This indexing grants no role assignment, implementation, endpoint, schema, provider, or backend-roadmap extension authority. `PRODUCT.md` §24 item 23 remains open until an Accepted decision is synchronized into canonical Product guidance.

DEC-0013 0.1.0 remains a Proposed, Product-owned decision with `Authoritative: false`. Option C is Product-preferred: guest and registered-customer Checkout are intended, without mandatory Account creation for purchase. Formal comparison, affected-owner and Security/Privacy review, and Product acceptance remain outstanding. This indexing authorizes no implementation, guest-order access mechanism, Contract change, or change to existing Identity, Customer, Checkout, Order or Payment authority. `PRODUCT.md` §24 item 4 remains open until an Accepted decision is synchronized into canonical Product guidance.

DEC-0014 0.1.0 remains a Proposed, Product-owned decision with `Authoritative: false`. Option C is Product-preferred: cancellation may be requested before confirmed Dispatch, including after fulfilment begins, subject to eligibility and safe coordination. After confirmed Dispatch, the preferred policy makes customer-facing cancellation unavailable and routes the customer to the separately governed Return process, without implying Return eligibility or approval. The preference is not Accepted policy; `PRODUCT.md` §24 item 10 remains open, DEC-0013 remains Proposed, and this indexing authorizes no implementation.

DEC-0015 0.2.0 remains Proposed and Product-owned. The three operational policy alternatives remain unselected, and `PRODUCT.md` §24 item 12 remains open. Inventory retains authority over reservation lifecycle and Available-to-Sell. Checkout, Order and Payment retain their separate responsibilities. The founder’s 2026-12-02 confirmation separately authorizes the isolated COM-D01–COM-D10 reservation and Available-to-Sell implementation under the recorded controlled policies and applicable independent review requirements. Operational duration defaults, customer-facing duration, public availability exposure and operational activation remain outside that authority.

DEC-0016 0.1.0 remains a Proposed, Product-owned decision with `Authoritative: false`; `PRODUCT.md` §24 item 11 remains unresolved. Return and Exchange eligibility and Refund policy alternatives remain unselected. Return retains Return lifecycle and assessment authority, Payment retains Refund execution authority, and Order, Shipping/Fulfilment, Inventory and Customer retain their respective authority boundaries. This indexing authorizes no Return Window, Exchange entitlement, Refund amount or method, provider, Contract change, policy acceptance or implementation.

DEC-0017 0.1.0 remains a Proposed, non-authoritative Product-owned decision. No Voucher and Promotion stacking alternative is selected; Pricing retains authoritative commercial calculation and applicability. `PRODUCT.md` §24 item 14 remains open. This indexing authorizes no policy selection or acceptance, Contract change or implementation.

DEC-0018 1.0.0 is Accepted, Product-owned, and authoritative within the bounded controlled Category integration scope, with consolidated accountable disposition dated 2026-12-08. The bounded Option A taxonomy policy is confirmed: root-only initial taxonomy, one exposed navigation tier, stable Category identities, zero-or-one direct Category membership per Product, unclassified Products permitted, explicit navigation enablement and withdrawal, withdrawal preserves membership, and independent Product publication authority. Category-aware Search and storefront browsing are within controlled scope. The representative synthetic assortment is accepted as sufficient for qualification. Approved contracts: Internal Category Creation and Reference v0.1.3, Internal Product Classification and Category Navigation v0.1.2, Internal Product Reference for Category Classification v0.1.2, and Controlled Storefront Category Search v0.3.0 with associated OpenAPI companions. Architecture concurs with Category-owned persistence, immutable lifecycle evidence, owner-local transactions, exact contextual authorization, bounded Search composition and controlled runtime isolation. Product, Pricing, Inventory, Identity and Administration ownership boundaries are preserved. Human implementation review acknowledged by founder on 2026-12-08. Denial telemetry determined not applicable until operational activation per T15 and §27 scope. Operational activation, live credentials, production data, operational Staff authorization and production release remain excluded. This acceptance authorizes controlled integration; it does not authorize operational deployment.

DEC-0019 1.0.0 is Accepted, Product-owned and authoritative within its decision scope, with Product-owner acceptance dated 2026-10-29. Option C — Hybrid Attribute Standards selects Apparel, Footwear and Accessories as initial Product-family contexts, with Product-owned Size and Colour as variant-defining concepts under explicit family-specific applicability. Apparel sizes are XS through XXXL; Footwear uses UK 3 through 13 with half sizes where applicable; Accessories support One Size and separately governed applicable configurations without universally requiring both Size and Colour. Canonical Colour normalization resolves Black, black and BLACK to BLACK (display label Black); unsupported values require explicit Product extension approval. Canonical applicable defining values establish Product-scoped Variant combination uniqueness; Fit and Material remain descriptive and cannot independently distinguish Variants. Stable Product and Variant identity, accepted membership and historical Order and other confirmed commercial meaning must survive versioned Attribute-standard evolution without silent reinterpretation. Category retains taxonomy/classification authority and Search remains a non-authoritative consumer; these Product families do not select Category taxonomy or Search policy. DEC-0018 is now Accepted for controlled integration. This change synchronizes the Decision Index only: `PRODUCT.md` synchronization remains outstanding and no completed canonical Product update, SKU format, database schema, API Contract, implementation or release readiness is claimed.

DEC-0020 0.1.0 remains a Proposed, non-authoritative Product-owned decision. Single-stage, risk-tiered and multi-stage CMS content-approval alternatives remain unselected. CMS retains editorial and policy presentation authority without owning source-Domain facts or underlying business policy; approval-readiness evidence is not final approval or publication authorization, and scheduling is intent rather than confirmed publication. DEC-0012 remains Proposed and `PRODUCT.md` §24 item 22 remains unresolved. No approver, Role, Permission, chain depth, publication guarantee or scheduler is selected; this indexing authorizes no policy acceptance, Contract change or implementation.

DEC-0021 0.1.0 remains a Proposed, non-authoritative Product-owned decision. Minimal, contextual and proactive Stock availability messaging alternatives remain unselected. Inventory retains authority for Stock, Available-to-Sell and availability uncertainty; CMS, Search, Cart and storefront presentation cannot override Inventory truth. Unknown, stale and conflicting evidence cannot be presented as confirmed availability. No low-stock threshold or scarcity claim is authorized, and Checkout still requires current Inventory revalidation. No channel, trigger, notification guarantee, replenishment commitment or implementation mechanism is selected. `PRODUCT.md` §24 item 17 remains unresolved; this indexing grants no Product Decision acceptance or implementation authority.

DEC-0022 0.1.0 remains a Proposed, non-authoritative Product-owned decision. Its three reporting policy alternatives remain unselected, and distinct report and export catalogues have no approved initial selection. Intended audiences do not grant Authorization. Reporting does not own source-Domain truth; source lineage, freshness, uncertainty, correction and historical meaning remain governed. Customer privacy, Consent where applicable, minimization and lawful purpose remain binding. No KPI or financial formula, retention period, format, provider, distribution mechanism or schedule is selected. `PRODUCT.md` §24 item 21 remains unresolved; this indexing grants no policy acceptance or implementation authority.

DEC-0023 0.1.0 remains a Proposed, non-authoritative Product-owned decision. Its three Wishlist behaviour alternatives remain unselected. Customer ownership of saved-interest associations is conditional on Approved Product policy; guest saved-interest behaviour and guest identity are not approved. DEC-0013 remains Proposed. Wishlist associations cannot establish Product publication, Price, Stock, Stock Reservation, Cart intent, Checkout eligibility or Order authority. No guest persistence, cross-device synchronization, guest-to-account merging, retention period, sharing, alerts, notifications, Roles, Permissions or access grants are selected. `PRODUCT.md` §24 item 16 remains unresolved; this indexing grants no Product Decision acceptance or implementation authority.

DEC-0024 0.1.0 remains a Proposed, non-authoritative Product-owned decision. Its three initial back-order and pre-order policy alternatives remain unselected and unranked. Back-order and pre-order are distinct candidate commercial promises, not Approved Inventory Stock states or enabled purchase capabilities. Existing Inventory Stock, Available-to-Sell, Stock Reservation and Checkout revalidation safeguards remain authoritative; unavailable, stale, insufficient or uncertain Stock evidence cannot authorize unsupported progression. DEC-0015, DEC-0017 and DEC-0021 remain Proposed and confer no back-order or pre-order authority. No purchase eligibility, negative Stock, reservation behaviour, replenishment commitment, release or delivery date, Payment treatment, customer message, Contract, provider or technical mechanism is selected. `PRODUCT.md` §24 item 13 remains unresolved; indexing grants no comparative evaluation, Product policy acceptance or implementation authority.

DEC-0025 0.1.0 remains a Proposed, non-authoritative Product-owned decision. Its three Marketing Consent and communication-Preference alternatives remain unselected and unranked. Marketing Consent, Preferences, lawful basis, communication classification and Authorization remain distinct. Customer owns Consent and Preference truth; Notifications owns delivery orchestration and outcomes, not permission or Product policy; Identity and CMS retain their existing boundaries. Transactional and service communications remain distinct from optional marketing. No marketing Consent is inferred from purchases, Account creation, Wishlist activity, Preferences, contact details or prior delivery. Withdrawal, suppression, uncertainty, privacy and Security safeguards remain authoritative. DEC-0022 and DEC-0023 remain Proposed. No lawful basis, category, channel, default, mechanism, provider, Contract, retention period, send rule or implementation is selected. `PRODUCT.md` §24 item 19 remains unresolved; indexing grants no evaluation, Product policy acceptance or implementation authority.

DEC-0026 0.1.0 remains a Proposed, non-authoritative Product-owned decision. Its three support-channel and service-expectation alternatives remain unselected and unranked. Product owns customer-facing support policy; Administration coordinates only governed, purpose-bound support and escalation activities. Customer retains Customer-data authority, while Notifications owns governed delivery outcomes, not support policy or issue resolution. Identity, Authorization, privacy and Security safeguards remain authoritative. No support channel, operating hours, response target, resolution guarantee, staffing model, escalation route, provider, Contract, schema, Architecture mechanism or implementation is selected; no existing support channel or operational process is implied. `PRODUCT.md` §24 item 18 remains unresolved, and item 24 remains separately unresolved. Indexing grants no comparative evaluation, Product policy acceptance or implementation authority.

DEC-0027 0.1.0 remains a Proposed, non-authoritative Product-owned decision. Its three operational escalation alternatives remain unselected and unranked. Product owns the unresolved policy; Operations and Administration coordinate only within separately approved authority. Customer, Notifications, Identity, Security and every owning Domain retain their established authority. DEC-0012 remains Proposed and grants no Staff Role or Permission; DEC-0026 and `PRODUCT.md` §24 item 18 remain separately unresolved, while item 24 remains open. No staffing model, case owner, escalation route, approval chain, support target, Contract, schema, mechanism or implementation is selected, and no production support process is implied. Indexing grants no comparative evaluation, Product policy acceptance or implementation authority.

DEC-0028 0.1.1 remains a Proposed, non-authoritative Product-owned decision. Its three payment-method breadth alternatives remain unselected and unranked. `PRODUCT.md` §24 item 6 remains unresolved, and `ARCHITECTURE.md` §34 item 5 remains separately unresolved. Product owns the payment-method policy question; Architecture owns the separate provider-selection ADR. Payment retains authoritative Payment state and validated provider-evidence requirements, while Checkout and Order retain their established boundaries. Finance, Security and Operations safeguards remain applicable. No payment method, provider, commercial terms, Contract, API, schema, mechanism or implementation is selected. Indexing grants no comparative evaluation, Product policy acceptance, Architecture provider selection or implementation authority. The record references deferred [PAYMENT-07](../../ROADMAP.md#payment-07--delegated-payments-and-shareable-payment-requests) for future compatibility review.

DEC-0029 0.1.0 remains a Proposed, non-authoritative Product-owned decision. Its three shipping-policy alternatives remain unselected and unranked. `PRODUCT.md` §24 item 7 remains unresolved; item 8 remains separately unresolved, as does `ARCHITECTURE.md` §34 item 6. Product owns customer-facing shipping policy. Shipping owns delivery choices, quotation evidence, Shipment lifecycle and authoritative delivery outcomes; Checkout and Order retain their established boundaries. Finance, Pricing, Operations, Security and Legal/Privacy responsibilities remain preserved. DEC-0014 and DEC-0016 remain Proposed. No carrier, delivery service, geography, guarantee, fee, threshold, Contract, API, schema, mechanism or implementation is selected. Indexing grants no comparative evaluation, Product policy acceptance, Architecture provider selection or implementation authority.

DEC-0030 0.1.0 remains a Proposed, Product-owned, non-authoritative decision with exactly three alternatives unselected and unranked; `PRODUCT.md` §24 item 8 remains unresolved. DEC-0017, DEC-0029, DEC-0014 and DEC-0016 remain Proposed. Pricing retains authoritative commercial calculation and Promotion application; Shipping retains delivery choices and quotation evidence; Cart remains provisional; Checkout revalidates Pricing and Shipping; Order retains historical commercial evidence; and Payment retains financial transaction truth. Architecture provider-selection authority remains separate, with Finance, Operations, Security and Legal/Privacy reviews applicable. No free-delivery entitlement, threshold, promotion, fee, eligibility, stacking rule, calculation formula, provider, Contract, technical mechanism or implementation is selected. Indexing authorizes no comparative evaluation, policy acceptance, Specification change or implementation.

DEC-0031 0.1.0 remains a Proposed, Product-owned, non-authoritative decision with exactly three alternatives unselected and unranked. `PRODUCT.md` §24 item 9 remains unresolved; item 25 remains separately unresolved. Qualified Finance/Tax and Legal validation is mandatory before policy selection; no South African tax law is interpreted or compliance established. Pricing retains governed authoritative tax-related commercial calculation; Order retains confirmed historical commercial evidence; Checkout retains current authoritative commercial revalidation; Payment retains financial transaction truth; Shipping retains delivery and quotation evidence; and Return retains Return lifecycle and assessment authority. Security and Privacy safeguards remain applicable. No Tax Inclusive or Tax Exclusive treatment, rate, formula, invoice rule, Credit Note policy, accounting treatment, Contract, technical mechanism or implementation is selected. Indexing authorizes no comparative evaluation, policy acceptance, Specification change or implementation.

DEC-0032 0.1.0 remains a Proposed, Product-owned, non-authoritative decision with exactly three alternatives unselected and unranked; `PRODUCT.md` §24 item 15 remains unresolved and no Version 1 Product-review capability is committed. Product owns the capability-adoption decision but does not automatically own customer-generated review content. Review-content ownership, submission eligibility, purchase verification, moderation, publication, removal and retention remain unresolved. Product, Customer, Identity, Order, CMS, Search, Administration, Reporting and Notifications authority boundaries remain intact; Security, Privacy and Legal review remains required. No Review Domain, API, Contract, Event, Message, schema, Architecture, technical mechanism or implementation is authorized. Indexing authorizes no comparative evaluation, alternative selection, policy acceptance or implementation.

DEC-0033 0.1.0 remains a Proposed, Product-owned, non-authoritative decision with exactly three alternatives unselected and unranked; `PRODUCT.md` §24 item 20 remains unresolved. No initial analytics provider or event taxonomy is selected, and no customer-behaviour tracking is authorized. Product measurement obligations remain; essential operational telemetry cannot be repurposed as behavioural analytics without separately approved governance. Product capability authority remains separate from Architecture and provider selection. Customer, Identity, Reporting, Search, Cart, Checkout, Order, Payment, CMS and Notifications boundaries remain intact. Consent, lawful purpose, minimization, ownership, lineage, access, retention, deletion and third-party processing remain unresolved where applicable; Security, Privacy/Legal, Architecture and affected-owner review remain required. No Analytics Domain, event schema, SDK, Contract, instrumentation or implementation is authorized. Indexing authorizes no comparative evaluation, alternative selection, policy acceptance or implementation.

DEC-0034 0.1.0 remains a Proposed, Product-owned, non-authoritative decision; its three branding approaches remain unselected and unranked, and `PRODUCT.md` §24 item 1 remains unresolved. No final brand name, visual identity, logo, colour palette, typography, imagery system or asset collection is selected or approved. No trademark clearance, ownership, licence, research or stakeholder approval is asserted. Product retains final brand-selection authority and Design/UX retains visual-system review authority; Storefront and CMS consume approved brand inputs without selecting the identity, while Product and Category Domain authority remains unchanged. Accessibility, rights, licensing, suitability and affected-owner evidence remain required, and Architecture or provider choices remain separate. No Brand Domain, Contract, platform, implementation or rollout is authorized. Indexing authorizes no comparison, selection, acceptance or implementation.

DEC-0035 0.1.0 remains a Proposed, Product-owned, non-authoritative decision; `PRODUCT.md` §24 item 25 remains unresolved, while DEC-0031 and item 9 remain separately Proposed and unresolved. DEC-0035 does not supersede DEC-0031. Its three policy approaches remain unselected and unranked. No South African tax, Invoice, Credit Note, correction or Refund-document policy is selected; no tax calculation, document issuance, numbering, accounting treatment or legal interpretation is approved. Product retains commercial policy authority, qualified Finance/Tax and Legal validation remains required, and Pricing, Checkout, Order, Payment, Return and Reporting authority boundaries remain unchanged. Security and Privacy safeguards remain applicable. No Tax, Invoice or Credit Note Domain or document-issuance owner is created. Shared tax-display and Invoice terminology must be reconciled with DEC-0031 before acceptance. Evaluation, acceptance, Specification and Contract changes, and implementation remain separate gates.

DEC-0036 0.1.0 remains a Proposed, Product-owned, non-authoritative decision addressing `PRODUCT.md` §24 item 26; its fraud-screening approach and manual-review workflow remain unresolved, and its three conditional policy alternatives are unselected and unranked. Existing Product and Security safeguards remain binding. Identity, Customer, Checkout, Order, Payment, Administration, Notifications, Reporting, Operations and Architecture authority boundaries remain unchanged. No Fraud Domain or fraud-scoring authority is created, no Staff Role or Permission is granted, and no Order or Payment hold or lifecycle change is introduced. No provider, customer notification rule, manual-review workflow or implementation is selected or authorized. Comparative evaluation, affected-owner review, Product acceptance, Specification and Contract changes, and implementation remain separate governance gates.

DEC-0037 0.1.0 remains a Proposed, Product-owned, non-authoritative decision addressing `PRODUCT.md` §24 item 27; Product data import, export and migration requirements remain unresolved. Its three conditional policy alternatives are unselected and unranked, and import, export and migration may be considered independently. Product remains authoritative for Product identity, validation, lifecycle, publication and historical integrity; Category, Administration, Search, CMS, Reporting, Identity, Security, Architecture and Operations boundaries remain unchanged. No Data Migration Domain or import, export or migration capability is created or authorized. No source, format, mapping, provider, Staff Role, Permission, API or Event Contract, lifecycle change or migration mechanism is selected. Product data migration remains distinct from technical database-schema migration. Comparative evaluation, affected-owner review, Security and Privacy review, Product acceptance, Architecture decisions, Specification and Contract changes, and implementation remain separate governance gates.

DEC-0038 0.1.0 remains a Proposed, Product-owned, non-authoritative decision addressing `PRODUCT.md` §24 item 28; Customer data export, correction, deletion and Account closure remain unresolved. Its three conditional approaches are unselected and unranked, and the four concerns may be evaluated separately. Customer retains Customer data and Account business authority; Identity retains credentials, Sessions, Authentication and trusted identity evidence; and Order, Payment and other owning Domains retain historical and transactional authority. Account closure does not automatically imply Identity deletion or historical-record erasure. Security and Privacy controls remain binding. No legal interpretation, retention period, deletion mechanism or workflow is selected; no Data Rights Domain, Staff Role, Permission, API, Event or Message Contract, or implementation is created or authorized. Evidence collection, qualified Privacy/Legal and affected-owner review, comparative evaluation, Product acceptance, Architecture, Specification, Contract and implementation governance remain separate gates.

DEC-0039 0.1.0 remains a Proposed, Product-owned, non-authoritative decision addressing `PRODUCT.md` §24 item 29. Gift cards, store credit and promotional credit remain separate unresolved concerns. Its three conditional approaches are unselected and unranked. No credit instrument, monetary balance, ledger or balance-owning Domain is established or approved. Existing Pricing, Cart, Checkout, Payment, Order, Return, Customer, Administration, Reporting and Security authority boundaries remain unchanged. No issuance, redemption, adjustment, restoration, transfer, Refund-to-credit conversion, financial or tax treatment, Staff Role, Permission, provider, API, Event or Message Contract, or implementation is authorized. Evidence collection, Finance/Tax and Legal review, Security and Operations review, affected-owner review, comparative evaluation, Product acceptance, Architecture, Specification, Contract and implementation governance remain separate gates.

DEC-0040 0.1.0 remains a Proposed, Product-owned, non-authoritative decision addressing `PRODUCT.md` §24 item 30. Launch date, release scope and post-launch support window remain distinct unresolved Product concerns; its three conditional planning approaches are unselected and unranked. No launch date, release baseline, audience, support duration, staffing, SLA, escalation ownership or production commitment is approved. DEC-0026 and DEC-0027 remain Proposed. Existing Product, Security, Architecture, Testing, accessibility, operational and production gates remain binding; none is claimed to have passed. Evidence collection, comparative evaluation, Product acceptance, operational readiness, release authorization and implementation remain separate governance stages. Acceptance of DEC-0040 alone would not authorize deployment or production launch.

## 50. Decision Index Maintenance

The owner of a new or changed decision record MUST update this index in the same change. Maintenance MUST ensure:

- every Proposed and Accepted durable decision is indexed;
- Rejected records retained for durable context remain clearly identified;
- Superseded records remain indexed and traceable;
- status changes are synchronized;
- supersession references are bidirectional and current;
- owners, dates, titles, and links match the record;
- stale or broken links are corrected; and
- history and evidence are never fabricated.

Periodic review SHOULD reconcile the index with actual files in both governed Decision Record locations established under section 10.

## 51. AI Use of Decision Records

AI Agents SHOULD read applicable decision records before proposing cross-cutting or difficult-to-reverse changes. They MUST distinguish Accepted decisions from Proposed, Rejected, and Superseded records and MUST follow the current governing source.

AI Agents MUST NOT revive a Rejected or Superseded approach as current authority without new evidence and applicable approval. Plans and change summaries SHOULD cite relevant identifiers when doing so improves traceability. An AI Agent MUST NOT fabricate a decision, approval, alternative, status, or evidence.

## 52. Decision Drift

Decision drift includes:

- implementation contradicting an Accepted decision;
- a Canonical Document diverging from a decision that required its update;
- a decision referencing removed components or obsolete Contracts;
- a Superseded record still being treated as current;
- the repository adopting an alternate pattern without an explicit decision; or
- the index no longer matching actual records.

Material drift MUST trigger review and correction of the implementation, record, index, or governing source according to current authority. Existing behavior alone MUST NOT be treated as approval.

## 53. Decision Review Triggers

A decision SHOULD be reviewed when:

- a material assumption or Requirement changes;
- provider capability, Contract, cost, support, or Risk changes;
- scale or measured performance invalidates a constraint;
- an incident exposes a flaw or missing consequence;
- the security posture or threat model changes;
- Product direction, Architecture, ownership, or operating context changes;
- applicable law, regulation, or contractual obligation materially changes; or
- implementation or decision drift is detected.

A review does not imply reversal. It MUST confirm, amend through permitted factual correction, or supersede the record as appropriate.

## 54. Forbidden Decision Practices

The following are prohibited:

- making a material decision only in undocumented chat;
- hiding a material choice solely in pull-request comments, tickets, or implementation;
- retroactively rewriting Accepted history instead of recording supersession;
- fabricating alternatives, evidence, approval, or decision records;
- claiming Accepted status without the required authority;
- using a Decision Record to bypass a Security Exception or another formal exception process;
- using Vision as approval for future Product scope;
- treating a Payment Redirect or client-reported Payment success as authoritative Payment evidence;
- inventing repository-wide technology standards in a local decision;
- leaving Superseded decisions appearing current;
- using a decision record as a backlog or issue tracker; and
- treating an implemented local pattern as authority merely because it exists.

## 55. Decision-Recording Exceptions

An exception to the requirement to create or update a decision record MUST document:

- the exact recording requirement being waived;
- reason and affected scope;
- accountable owner and authorized approver;
- Risk and consequences;
- approval date and expiry date;
- compensating traceability, such as a linked review or release record; and
- remediation plan and tracking reference.

The exception MUST be explicit, time-bound, auditable, and reviewed before expiry. It MUST NOT waive the underlying Product, Architecture, security, testing, coding, documentation, Contract, or other repository governance. If the underlying Requirement needs an exception, the applicable governing standard's exception process is separately REQUIRED.

## 56. Decision Compliance Matrix

| Concern | Governing Source | Decision Responsibility | Evidence / Review Signal |
| --- | --- | --- | --- |
| Governance | `AGENTS.md` | Follow repository authority and the Decision Hierarchy | Authority and approval review |
| Terminology | `GLOSSARY.md` | Use exact canonical language | Terminology review |
| Vision | `VISION.md` | Align current choices with durable direction without creating scope | Strategic alignment review |
| Product | `PRODUCT.md` | Trace Product scope, semantics, policy, and Requirement decisions | Product approval and source update |
| Architecture | `ARCHITECTURE.md` | Record material technical choices without replacing the baseline | Accepted ADR and Architecture update |
| Security | `SECURITY-STANDARDS.md` | Record security rationale without bypassing controls | Security review or Security Exception |
| Testing | `TESTING-STANDARDS.md` | Record material verification strategy choices | Test evidence or Testing Exception |
| Coding | `CODING-STANDARDS.md` | Record repository-wide implementation choices | Code review or Coding Exception |
| Engineering Principles | `ENGINEERING-PRINCIPLES.md` | Apply durable decision heuristics within constraints | Decision rationale |
| Documentation | `DOCUMENTATION-STANDARDS.md` | Maintain complete, current, traceable records | Documentation review or Documentation Exception |
| APIs | Approved API Contract; `ARCHITECTURE.md` | Record compatibility and consumer impact | Contract and migration review |
| Events | `ARCHITECTURE.md`; approved event Contract | Record ownership and delivery semantics | Schema and consumer review |
| Data | `ARCHITECTURE.md`; owning domain source | Preserve authoritative ownership and integrity | Data, migration, and recovery review |
| Payments | `PRODUCT.md`; `SECURITY-STANDARDS.md` | Preserve authoritative provider evidence and financial correctness | Idempotency, reconciliation, and Audit Records |
| Inventory | `PRODUCT.md`; `ARCHITECTURE.md` | Preserve Inventory ownership and invariants | Concurrency and recovery evidence |
| Identity | `SECURITY-STANDARDS.md`; `ARCHITECTURE.md` | Preserve trusted access and privilege boundaries | Authorization and security review |
| Providers | `ARCHITECTURE.md`; applicable Contract | Record selection, failure, lock-in, and exit impact | Provider and operational review |
| AI | `AGENTS.md`; `SECURITY-STANDARDS.md` | Bound data, permission, authority, and Human Approval Gates | Security evaluation and human review |
| Exceptions | Applicable governing standard | Link but do not replace formal exception governance | Approval, controls, expiry, and remediation |

### Compliance Interpretation

`DECISIONS.md` governs how durable decisions are recorded and indexed. It MUST NOT override the content authority of governing sources. Evidence and an Accepted record demonstrate a reviewed choice; they do not silently amend a Canonical Document.

## 57. Related Documents

- `.ai/core/AGENTS.md`
- `.ai/core/GLOSSARY.md`
- `.ai/core/VISION.md`
- `.ai/core/PRODUCT.md`
- `.ai/core/ARCHITECTURE.md`
- `.ai/core/SECURITY-STANDARDS.md`
- `.ai/core/TESTING-STANDARDS.md`
- `.ai/core/CODING-STANDARDS.md`
- `.ai/core/ENGINEERING-PRINCIPLES.md`
- `.ai/core/DOCUMENTATION-STANDARDS.md`
- `.ai/core/DESIGN-SYSTEM.md`

## 58. Revision History

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 1.0.135 | 2026-12-08 | Approved | Accepted DEC-0018 v1.0.0 for controlled Category integration. Approved Category contracts. Synchronized Decision Index. |
| 1.0.134 | 2026-12-07 | Approved | Recorded DEC-0050 acceptance, synchronized scoped effectivity and indexed DEC-0018 v0.2.6. |
| 1.0.133 | 2026-12-07 | Approved | Linked the pending DEC-0050 architecture review and exact CATEGORY-D implementation-entry condition. |
| 1.0.132 | 2026-12-07 | Approved | Recorded the founder’s bounded CATEGORY-D authorization in DEC-0018 v0.2.5 and indexed the Proposed repository governance amendment DEC-0050. |
| 1.0.131 | 2026-12-07 | Approved | Indexed DEC-0018 0.2.4 Proposed, the restored CATEGORY-C qualification and the pending CATEGORY-D withdrawal amendment. |
| 1.0.130 | 2026-12-06 | Approved | Indexed DEC-0018 0.2.3 Proposed and Draft contract 0.1.3 after founder confirmation of bounded Option A Product direction. Retained adoption and human review gates. |
| 1.0.129 | 2026-12-06 | Approved | Synchronized DEC-0018 0.2.2 Proposed and Draft contract 0.1.2 with controlled Category adoption preparation and security assurance. |
| 1.0.128 | 2026-12-06 | Approved | Synchronized DEC-0018 0.2.1 Proposed and its Draft 0.1.1 contract with CATEGORY-C technical qualification. Controlled adoption remains pending. |
| 1.0.127 | 2026-12-05 | Approved | Indexed DEC-0018 0.2.0 Proposed and its Draft Category creation and reference contract without adopting taxonomy policy or granting implementation authority. |
| 1.0.126 | 2026-12-05 | Approved | Indexed the DEC-0001 prospective Gradle 8.14.8 admission target, current develop evidence and required Wrapper consistency check. Effectiveness remains conditional on accountable review, required CI and authorized integration. |
| 1.0.125 | 2026-12-03 | Approved | Recorded the Gradle 8.14.7 baseline restoration path and deferred prospective 8.14.8 admission outside PRODUCT-05 integration. Preserved earlier evidence and applicable reviews. |
| 1.0.124 | 2026-12-03 | Approved | Indexed the prospective DEC-0001 Gradle 8.14.8 conditional Engineering and Security disposition and verified candidate evidence. Effectiveness remains subject to applicable review and authorized integration. |
| 1.0.123 | 2026-12-03 | Approved | Synchronized the DEC-0028 v0.1.1 deferred PAYMENT-07 cross-reference while preserving Proposed status and unselected method and provider policy. |
| 1.0.122 | 2026-12-02 | Approved | Synchronized Proposed DEC-0015 v0.2.0 with the separately authorized controlled reservation and availability scope, preserving unresolved operational policy and applicable independent review. |
| 1.0.121 | 2026-12-02 | Approved | Synchronized DEC-0045 v1.1.0 with actual founder confirmation dated 2026-12-02 authorizing controlled implementation subject to independent review. |
| 1.0.120 | 2026-12-01 | Approved | Synchronized Accepted DEC-0045 v1.1.0 with the isolated Stock implementation disposition and retained operational gates. |
| 1.0.119 | 2026-12-01 | Approved | Synchronized Proposed DEC-0044 v0.3.0 with the controlled Pricing disposition and preserved operational gates. |
| 1.0.118 | 2026-11-30 | Approved | Synchronized Proposed DEC-0042 v0.10.0 with the founder’s conditional PUB-D01–PUB-D27 dispositions and bounded isolated implementation scope, preserving governing synchronization, applicable concurrence and operational activation gates. |
| 1.0.117 | 2026-11-27 | Approved | Synchronized Proposed DEC-0048 v0.2.1 with DISP-01 and recorded the integrated controlled persistence and screening baseline. Preserved existing comparison authority and recorded the M3B-05 isolated intent authorization after integration. |
| 1.0.116 | 2026-11-27 | Approved | Indexed the accountable registration dispositions and scoped controlled implementation eligibility after integration, with remaining mechanism, contract and operational gates preserved. |
| 1.0.115 | 2026-11-27 | Approved | Recorded the founder-led internal accountable appointment and its limits under existing decision authority and review rules. |
| 1.0.114 | 2026-11-27 | Approved | Synchronized Proposed registration mechanism qualification closure and pending accountable adoption dispositions. |
| 1.0.113 | 2026-11-26 | Approved | Indexed Proposed DEC-0048 and synchronized Proposed DEC-0010 and DEC-0011 qualification evidence and pending dispositions. |
| 1.0.112 | 2026-11-25 | Approved | Recorded the DEC-0001 Gradle 8.14.7 security amendment, effective after successful validation and authorized integration into develop. |
| 1.0.111 | 2026-11-10 | Approved | Synchronized Accepted ADR-0023, selecting enterprise-managed OIDC as the Staff authentication mechanism with Identity-owned verification, Staff association resolution and authoritative server-side Sessions; recorded project-owner dispositions across Architecture, Identity, Security and Administration while preserving separate provider, assurance-mapping, dependency, implementation, deployment and operational-activation gates and default-deny administrative Authorization. |
| 1.0.110 | 2026-11-06 | Approved | Synchronized DEC-0045 v1.0.0 Accepted following project-owner overall acceptance on 2026-11-06; recorded all seven completed accountable dispositions while preserving binding conditions, unresolved dependencies and separate implementation/operational authorization gates. |
| 1.0.109 | 2026-11-06 | Approved | Synchronized DEC-0045 v0.13.0 completed accountable Security, Identity and Administration ACCEPT WITH CONDITIONS dispositions; preserved all prior approvals and binding conditions, pending overall acceptance and implementation/operational restrictions. |
| 1.0.108 | 2026-11-05 | Approved | Synchronized DEC-0045 v0.8.0 bounded Security governance assessment SAD-01–SAD-06 PASS WITH CONDITIONS; preserved pending accountable Security-owner, Identity and Administration dispositions, overall acceptance and implementation/operational restrictions.                                                                                                                                                                                                                                                                                                                                                                                   |
| 1.0.107 | 2026-11-05 | Approved | Synchronized DEC-0045 v0.7.0 accountable Product affected-owner ACCEPT WITH CONDITIONS disposition POC-01–POC-06; preserved completed Inventory and Architecture dispositions, pending Security/Identity/Administration reviews, overall acceptance and implementation/operational restrictions. |
| 1.0.106 | 2026-11-05 | Approved | Synchronized DEC-0045 v0.6.0 bounded Product governance assessment PRD-01–PRD-06 PASS WITH CONDITIONS; preserved pending Product-owner disposition, remaining affected-owner reviews, overall acceptance and implementation/operational restrictions. |
| 1.0.105 | 2026-11-05 | Approved | Synchronized DEC-0045 v0.5.0 accountable Architecture-owner ACCEPT WITH CONDITIONS disposition across ARD-01–ARD-05 and AOC-01–AOC-06; preserved pending affected-owner reviews, overall acceptance and implementation/operational restrictions. |
| 1.0.104 | 2026-11-05 | Approved | Synchronized DEC-0045 v0.4.0 bounded Architecture assessment ARD-01–ARD-05 PASS with conditions; preserved pending Architecture-owner disposition, affected-owner reviews and all implementation/operational restrictions. |
| 1.0.103 | 2026-11-05 | Approved | Recorded DEC-0045 v0.3.0 Inventory technical-owner approval of ITD-01–ITD-08, preserved IBD-01–IBD-08 business approval, pending Architecture and affected-owner reviews, unresolved mechanisms and all implementation/operational restrictions. |
| 1.0.102 | 2026-11-05 | Approved | Recorded DEC-0045 v0.2.0 Inventory business-owner approval of IBD-01–IBD-08, preserving pending technical/Architecture dispositions, affected-owner reviews and implementation/operational restrictions. |
| 1.0.101 | 2026-11-04 | Approved | Indexed DEC-0045 0.1.0 as Proposed and non-authoritative, preserving pending accountable dispositions and all implementation and operational authorization gates. |
| 1.0.100 | 2026-11-04 | Approved | Recorded DEC-0044 0.2.0 Proposed with Product/business-only approval of A2, B1, C1 and D1 on 2026-11-04; preserved all other pending dispositions, DEC-0012 Proposed, DEC-0043 Accepted and blocked operational Pricing writes. |
| 1.0.99 | 2026-11-04 | Approved | Indexed DEC-0044 0.1.0 Proposed with bounded Variant base-price operational authorization options and pending accountable dispositions; preserved DEC-0012 Proposed, DEC-0043 Accepted and all implementation/authority boundaries. |
| 1.0.98 | 2026-11-03 | Approved | Synchronized DEC-0043 1.0.0 Accepted with explicit Product/business-owner acceptance and effective date 2026-11-03; recorded Product and Pricing specification synchronization without changing unrelated decisions or operational authorization. |
| 1.0.97 | 2026-11-03 | Approved | Indexed DEC-0043 0.1.0 Proposed for initial Variant-level V1 base-price assignment; Product/business-owner acceptance remains pending, with no Pricing specification change or implementation authority granted. |
| 1.0.96 | 2026-10-30 | Approved | Indexed DEC-0042 0.1.0 Proposed, recording confirmed Product-owner publication/content/media/lifecycle policy separately from existing Security requirements and pending accountable Security controls; granted no overall decision acceptance, canonical Product synchronization or implementation authority. |
| 1.0.95 | 2026-10-29 | Approved | Synchronized DEC-0019 1.0.0 to Accepted with Product-owner acceptance dated 2026-10-29; summarized Option C hybrid family applicability, canonical Size/Colour uniqueness, descriptive Fit/Material, stable identity and historical/versioned evolution safeguards; preserved Category/Search boundaries and DEC-0018 Proposed, with PRODUCT.md synchronization explicitly outstanding and no implementation claim. |
| 1.0.94 | 2026-10-16 | Approved | Registered DEC-0041 0.1.0 as a Proposed, non-authoritative Security Decision for the four unresolved post-expiry OpenPGP artifact signatures; preserved pending risk classification and Security/Architecture dispositions, undetermined exception applicability and withheld merge authorization. |
| 1.0.93 | 2026-10-14 | Approved | Indexed DEC-0040 as a Proposed, non-authoritative Product Decision Record for launch date, release scope and post-launch support window; preserved unresolved support dependencies and separate readiness, acceptance, release and implementation gates. |
| 1.0.92 | 2026-10-14 | Approved | Indexed DEC-0039 as a Proposed, non-authoritative Product Decision Record for gift cards, store credit and promotional credit; preserved unresolved financial, Domain ownership and implementation authority and separate downstream governance gates. |
| 1.0.91 | 2026-10-14 | Approved | Indexed DEC-0038 as a Proposed, non-authoritative Product Decision Record for Customer data requests and Account closure; preserved Customer/Identity and historical Domain authority, unresolved Privacy/Legal questions and separate downstream governance gates. |
| 1.0.90 | 2026-10-14 | Approved | Indexed DEC-0037 as a Proposed, non-authoritative Product Decision Record for Product data import, export and migration requirements; preserved unselected alternatives, Product source-of-truth authority, cross-domain boundaries and separate downstream governance gates. |
| 1.0.89 | 2026-10-14 | Approved | Indexed DEC-0036 as a Proposed, non-authoritative Product Decision Record for fraud screening and manual review policy; preserved unselected alternatives, existing safeguards, Domain authority and separate downstream governance gates. |
| 1.0.88 | 2026-10-14 | Approved | Indexed DEC-0035 0.1.0 as a Proposed, non-authoritative Product-owned South African tax, Invoice and Credit Note policy decision, preserving DEC-0031 reconciliation, unresolved items 9 and 25, qualified Finance/Tax and Legal validation, existing domain authority and separate downstream governance gates. |
| 1.0.87 | 2026-10-14 | Approved | Indexed DEC-0034 0.1.0 as a Proposed, non-authoritative Product-owned final-brand decision, preserving three unselected approaches, unresolved naming and visual identity, Product/Design authority, Storefront/CMS consumption boundaries, rights and accessibility requirements, and separate evaluation, acceptance and implementation gates. |
| 1.0.86 | 2026-10-14 | Approved | Indexed DEC-0033 0.1.0 as a Proposed, non-authoritative Product-owned initial analytics provider and event-taxonomy decision, preserving three unselected alternatives, unresolved provider, event, privacy and data-ownership questions, source-Domain authority, Product measurement obligations and separate evaluation, Architecture, acceptance and implementation gates. |
| 1.0.85 | 2026-10-14 | Approved | Indexed DEC-0032 0.1.0 as a Proposed, non-authoritative Product-owned Product-review support decision, preserving three unselected alternatives, unresolved review-content ownership and moderation, affected-domain authority boundaries, Security/Privacy/Legal dependencies, and later evaluation, acceptance and implementation gates. |
| 1.0.84 | 2026-10-14 | Approved | Indexed DEC-0031 0.1.0 as a Proposed, non-authoritative Product-owned initial tax-display and invoice-requirements decision, preserving unselected alternatives, qualified Finance/Tax and Legal review, domain authority boundaries, separate PRODUCT.md items 9 and 25, and later evaluation, acceptance and implementation gates. |
| 1.0.83 | 2026-10-14 | Approved | Indexed DEC-0030 0.1.0 as a Proposed, non-authoritative Product-owned free-delivery threshold and promotional-treatment policy, preserving unselected alternatives, Pricing and Shipping authority, related Proposed decisions and separate evaluation, acceptance and implementation gates. |
| 1.0.82 | 2026-10-14 | Approved | Indexed DEC-0029 0.1.0 as a Proposed, non-authoritative Product-owned Initial Shipping Policy and Delivery Expectations decision, preserving unselected shipping alternatives, Shipping authority, separate Architecture provider selection, unresolved free-delivery and commerce policies, and independent evaluation, acceptance, Contract and implementation gates. |
| 1.0.81 | 2026-10-13 | Approved | Indexed DEC-0028 0.1.0 as a Proposed, non-authoritative Product-owned Initial Payment Methods and Provider Policy decision, preserving unselected method-breadth alternatives, separate Architecture provider selection, Payment safety, and independent evaluation, acceptance, Contract and implementation gates. |
| 1.0.80 | 2026-10-13 | Approved | Indexed DEC-0027 0.1.0 as a Proposed, non-authoritative Product-owned Production Customer-Service and Operational Escalation Process decision, preserving unselected alternatives, DEC-0026 and DEC-0012 boundaries, owning-Domain authority and separate evaluation, acceptance and implementation gates. |
| 1.0.79 | 2026-10-13 | Approved | Indexed DEC-0026 0.1.0 as a Proposed, non-authoritative Product-owned Customer-Support Channels and Service Expectations Policy decision, preserving unselected alternatives, existing Domain boundaries, separately unresolved Product items 18 and 24, and independent evaluation, acceptance and implementation gates. |
| 1.0.78 | 2026-10-13 | Approved | Indexed DEC-0025 0.1.0 as a Proposed, non-authoritative Product-owned Marketing Consent and Communication Preferences Policy decision, preserving unselected alternatives, Customer and Notifications ownership, privacy and permission safeguards, unresolved Product item 19, and separate evaluation, acceptance and implementation gates. |
| 1.0.77 | 2026-10-13 | Approved | Indexed DEC-0024 0.1.0 as a Proposed, non-authoritative Product-owned Back-order and Pre-order Support Policy decision, preserving unselected alternatives, distinct commercial promises, Inventory and Checkout safeguards, unresolved Product item 13, related Proposed decisions and separate evaluation, acceptance and implementation gates. |
| 1.0.76 | 2026-10-13 | Approved | Indexed DEC-0023 0.1.0 as a Proposed, non-authoritative Product-owned Wishlist Behaviour decision, preserving conditional Customer ownership, guest identity boundaries, source-Domain authority, unresolved DEC-0013 and Product item 16, and separate acceptance and implementation gates. |
| 1.0.75 | 2026-10-13 | Approved | Indexed DEC-0022 0.1.0 as a Proposed, non-authoritative Product-owned Reporting and Exports Policy decision, preserving distinct catalogues, source-Domain authority, purpose-versus-authorization separation, privacy and financial safeguards, and unresolved Product item 21. |
| 1.0.74 | 2026-10-13 | Approved | Indexed DEC-0021 0.1.0 as a Proposed, non-authoritative Product-owned Stock Availability Messaging Policy decision, preserving Inventory authority, uncertainty safeguards, Checkout revalidation and unresolved Product policy. |
| 1.0.73 | 2026-10-13 | Approved | Indexed DEC-0020 0.1.0 as a Proposed, non-authoritative Product-owned CMS Content Approval and Scheduling Policy decision; preserved unselected approval alternatives, CMS versus source-Domain authority, approval-readiness and scheduling boundaries, unresolved DEC-0012 and PRODUCT.md §24 item 22, without authorizing approval-chain selection, publication guarantees, acceptance, Contract changes or implementation. |
| 1.0.72 | 2026-10-13 | Approved | Indexed DEC-0019 0.1.0 as a Proposed, non-authoritative Product-owned Product Variant and Attribute Standards decision; preserved unselected policy alternatives, Product-owned Variant and Attribute authority, Category and Search boundaries, unresolved PRODUCT.md §24 item 3 and DEC-0018, without authorizing standard selection, acceptance, Contract changes or implementation. |
| 1.0.71 | 2026-10-13 | Approved | Indexed DEC-0018 0.1.0 as a Proposed, non-authoritative Product-owned Initial Catalogue Taxonomy Policy decision; preserved unselected taxonomy alternatives, Category and Product ownership boundaries, Search/CMS consumer authority and unresolved PRODUCT.md §24 item 2, without authorizing policy selection, acceptance, Contract changes or implementation. |
| 1.0.70 | 2026-10-13 | Approved | Indexed DEC-0017 0.1.0 as a Proposed, non-authoritative Product-owned Voucher and Promotion Stacking Policy decision; preserved unselected policy alternatives, Pricing calculation authority and unresolved PRODUCT.md §24 item 14, without authorizing policy selection, acceptance, Contract changes or implementation. |
| 1.0.69 | 2026-10-13 | Approved | Indexed DEC-0016 0.1.0 as a Proposed, non-authoritative Product-owned Returns, Exchanges, and Refund Policy decision; preserved unselected alternatives, Return lifecycle and Payment Refund execution authority, separate affected-domain boundaries and unresolved PRODUCT.md §24 item 11, without authorizing policy selection, acceptance, Contract changes or implementation. |
| 1.0.68 | 2026-10-13 | Approved | Indexed DEC-0015 0.1.0 as a Proposed, non-authoritative Product-owned Stock Reservation duration decision; preserved three unselected alternatives, Inventory authority and separate Checkout, Order and Payment boundaries, kept Product §24 item 12 open, and granted no duration, trigger, Contract, acceptance or implementation authority. |
| 1.0.67 | 2026-10-13 | Approved | Indexed DEC-0014 0.1.0 as a Proposed, non-authoritative Product-owned Order cancellation eligibility and cutoff decision; recorded Option C as Product-preferred before confirmed Dispatch with separately governed post-dispatch Return routing, kept Product §24 item 10 open and DEC-0013 Proposed, and granted no policy acceptance or implementation authority. |
| 1.0.66 | 2026-10-13 | Approved | Indexed DEC-0013 0.1.0 as a Proposed, non-authoritative Product-owned guest Checkout and Account decision; recorded Option C as Product-preferred while preserving outstanding comparison, affected-owner and Security/Privacy review, Product §24 item 4 as open, and no acceptance, Contract change or implementation authority. |
| 1.0.65 | 2026-10-13 | Approved | Indexed DEC-0012 0.1.0 as a Proposed, Product-owned administrative role and permission matrix decision; preserved mandatory RBAC, contextual Authorization, Identity and owning-Domain boundaries, left all options unselected and Product §24 item 23 unresolved, and granted no acceptance, implementation or backend-roadmap authority. |
| 1.0.64 | 2026-10-10 | Approved | Synchronized DEC-0011 0.5.0 Proposed/deferred with the completed 0.4.0 comparative Outcome C — NO REPOSITORY-SPECIFIC DISCRIMINATOR DEMONSTRATED and its CONSUMED / EXHAUSTED authorization; preserved the separately exhausted 0.2.0 Outcome A and consistent read-only selection review, selected no code, link/token or hybrid, and created no new evaluation, acceptance, implementation or Product/Architecture/Security/Contract authority. |
| 1.0.63 | 2026-10-10 | Approved | Synchronized DEC-0011 0.4.0 Proposed: preserved the completed 0.2.0 Outcome A and consumed/exhausted authorization, recorded the subsequent read-only selection review's Outcome C for lack of a repository-specific discriminator, and authorized exactly one new finite static comparative evaluation with A/B/C/D exits and stop/exhaustion limits; selected no mechanism, production envelope, provider, dependency, Architecture or Contract, created no acceptance, prototype or implementation authority, and preserved DEC-0008/IEVE and unresolved DEC-0009/DEC-0010. |
| 1.0.62 | 2026-10-10 | Approved | Synchronized DEC-0011 0.3.0 Proposed after its single-use 0.2.0 bounded evaluation reached durable Outcome A — EVIDENCE SUFFICIENT FOR LATER SELECTION REVIEW; recorded the authorization CONSUMED / EXHAUSTED and permitted only later separately reviewed mechanism selection/acceptance consideration; selected no mechanism, production security envelope, provider, dependency, Architecture or Contract, created no implementation or renewed evaluation authority, and preserved DEC-0008/IEVE and unresolved DEC-0009/DEC-0010. |
| 1.0.61 | 2026-10-09 | Approved | Synchronized DEC-0011 0.2.0 Proposed authorization for exactly one bounded documentation/static-evidence evaluation with candidate and evidence limits, A/B/C outcomes, stop conditions and single-use exhaustion; performed no evaluation, selected no mechanism, provider or dependency, granted no implementation authority, changed no Contract or Architecture, and preserved DEC-0008/IEVE authority and unresolved DEC-0009/DEC-0010. |
| 1.0.60 | 2026-10-09 | Approved | Indexed DEC-0011 0.1.0 as a Proposed, non-authoritative Identity-owned Security Decision for the initial current-email verification mechanism; recorded the decision and evidence boundary without selecting a mechanism, provider or dependency, authorizing evaluation or implementation, or changing DEC-0008/IEVE authority and unresolved DEC-0009/DEC-0010 prerequisites. |
| 1.0.59 | 2026-10-07 | Approved | Synchronized DEC-0010 0.3.0 Proposed with completed 0.2.0 Outcome C — STOPPED / INCONCLUSIVE, consumed/exhausted authorization and deferral pending materially new evidence; preserved separate gates without strategy selection, acceptance, technical-infeasibility claims, renewed evaluation authority or implementation permission. |
| 1.0.58 | 2026-10-07 | Approved | Synchronized DEC-0010 0.2.0 Proposed authorization for exactly one bounded, single-use documentation/static evidence evaluation; recorded finite limits, terminal outcomes and separate gates without evaluation execution, strategy selection, acceptance, dependency/provider admission, Architecture approval/change or implementation authority. |
| 1.0.57 | 2026-10-07 | Approved | Indexed DEC-0010, Customer Password Blocklist Strategy, as 0.1.0 Proposed with future evidence requirements and authority boundaries; selected no strategy, provider, dataset or dependency, authorized no evaluation or implementation, and preserved DEC-0007 policy, separate dependency/Architecture gates and deferred DEC-0009. |
| 1.0.56 | 2026-10-06 | Approved | Synchronized DEC-0009 0.8.0 Proposed with completed 0.7.0 native evaluation, consumed/exhausted authorization and B. FEASIBILITY OR ADMISSION-READINESS BASIS NOT DEMONSTRATED; excluded the evaluated GNU Libidn2 2.3.8 arrangement from selection on current evidence only, without claiming universal native infeasibility; preserved prior history and separate gates; authorized no new evaluation, technology selection, dependency admission, Architecture change, acceptance or implementation. |
| 1.0.55 | 2026-10-04 | Approved | Synchronized DEC-0009 0.7.0 Proposed authorization for exactly one bounded native strict-IDNA2008 feasibility and admission-readiness evaluation, including evidence boundaries, A/B/C outcomes, stop conditions and separate dependency/Architecture gates; preserved both exhausted authorizations and ICU internal-codec Outcome B; executed no evaluation, selected no technology, admitted no dependency and granted no acceptance or implementation authority. |
| 1.0.54 | 2026-10-04 | Approved | Synchronized DEC-0009 0.6.0 Proposed with completion of its 0.5.0 evaluation and B. SUPPORTABILITY BASIS NOT DEMONSTRATED; recorded exhausted authorization and removal of direct ICU4J 78.3 `com.ibm.icu.impl.Punycode` use from the current candidate path; preserved evidence and unresolved strict-profile obligations; authorized no further evaluation, selected no technology, and neither accepted nor rejected DEC-0009. |
| 1.0.53 | 2026-10-03 | Approved | Synchronized DEC-0009 0.5.0 Proposed authorization for one bounded direct ICU4J 78.3 internal Punycode codec-supportability evaluation with explicit A/B/C exits; preserved the prior exhausted authorization and stopped evidence; performed no evaluation, selected no technology, admitted no dependency, and created no production implementation or acceptance authority. |
| 1.0.52 | 2026-10-02 | Approved | Synchronized DEC-0009 0.4.0 Proposed with durable evidence of the completed, stopped bounded evaluation and exhausted authorization; retained unresolved blockers and a recommendation-only future question without authorizing further evaluation, selecting a strategy, admitting dependencies, or creating implementation authority. |
| 1.0.51 | 2026-10-01 | Approved | Synchronized DEC-0009 0.3.0 Proposed authorization for one bounded, isolated technical evidence-gathering evaluation; preserved separate acceptance, dependency, and Architecture gates without selecting a strategy, library, or Unicode version, admitting a dependency, or creating production implementation authority. |
| 1.0.50 | 2026-10-01 | Approved | Synchronized DEC-0009 0.2.0 Proposed-scope clarification: preserved prohibited fallbacks and separate dependency/Architecture governance; bounded future separately authorized validation evaluation without selecting an implementation, admitting a dependency, or authorizing a spike or production implementation. |
| 1.0.49 | 2026-10-01 | Approved | Indexed DEC-0009, Customer Login IDNA2008 Implementation Strategy, as Proposed with strict-profile evaluation criteria, alternatives, reproducible evidence requirements, and separate acceptance, dependency-admission, and implementation gates; selected no implementation, admitted no dependency, and claimed no technical evaluation or acceptance. |
| 1.0.48 | 2026-09-30 | Approved | Synchronized DEC-0008 to Accepted with `PRODUCT.md` and the narrow affected Architecture open-decision statement, establishing mandatory verification of the current authoritative Customer login email before registration completion, Customer Authentication, Principal and Session establishment, Account access, or protected Customer functionality, together with current-email binding, deterministic re-verification and supersession semantics, and default denial while preserving provider, Contract, persistence, recovery, MFA, infrastructure, frontend, and implementation neutrality without claiming implementation completion. |
| 1.0.47 | 2026-09-30 | Approved | Indexed DEC-0008, Initial Customer Email Verification Policy, as Proposed with explicit registration, Authentication, Principal, Session, Account and protected-access gates, deterministic verification and login-email-change lifecycle boundaries, and default-denial, enumeration-resistance, privacy, compatibility, migration, and reversibility consequences without accepting the decision, resolving Product Decision 5, selecting a provider or Contract, or claiming implementation. |
| 1.0.46 | 2026-09-30 | Approved | Synchronized DEC-0007 to Accepted, establishing the initial Customer password policy with a 15-code-point minimum, repository-selected exact 64-code-point maximum after NFC normalization, complete-password compromised-value checking, fail-closed establishment and change behavior, no initial history or arbitrary periodic rotation, and password-manager and accessibility compatibility while preserving unresolved Product Decision 5 and separate provider, dependency, Contract, persistence, recovery, MFA, abuse-control, Security-standard, Architecture, and implementation authority. |
| 1.0.45 | 2026-09-30 | Approved | Indexed DEC-0007, Initial Customer Password Policy, as Proposed with evidence-backed length, Unicode/NFC, composition, compromised-password rejection, reuse/history, rotation, safe-disclosure, password-manager, accessibility, and compatibility boundaries without accepting the decision, synchronizing Product or Security standards, admitting a provider or dependency, defining Contracts or persistence, or claiming implementation. |
| 1.0.44 | 2026-09-30 | Approved | Synchronized ADR-0022 to Accepted, establishing the Identity-owned authoritative Identity-to-Customer association, Customer-owned Customer and Account business truth, Customer-coordinated registration through bounded Contracts, separate owner-local transactions, authoritative and unambiguous Customer-context resolution, default denial, reconciliation, and cardinality neutrality while preserving unresolved Product Decisions 5 and 28 and without claiming persistence, Contract implementation, dependency admission, or implementation completion. |
| 1.0.43 | 2026-09-30 | Approved | Indexed ADR-0022, Initial Identity–Customer/Account Association Strategy, as Proposed with an Identity-owned authoritative Identity-to-Customer association, Customer-owned Customer-to-Account truth, cardinality-neutral association boundaries, Customer-coordinated registration, separate owner transactions, default denial, reconciliation, and migration boundaries without accepting the decision or authorizing persistence, Contracts, policy, dependencies, or implementation. |
| 1.0.42 | 2026-09-30 | Approved | Synchronized DEC-0006 to Accepted, establishing the Identity-owned Customer Argon2id password-hashing and verification strategy and repository-defined `identity-customer-argon2id-v1` profile while preserving unresolved Product Decisions 5 and 28 and separate production implementation, capacity, SLO, persistence, API Contract, recovery, Customer MFA, and password-policy authority. |
| 1.0.41 | 2026-09-30 | Approved | Indexed DEC-0006, Customer Password Hashing and Verification Strategy, as Proposed with Argon2id, evidence-backed parameter authority, unique random salts, no initial pepper, self-describing verifier, upgrade, compatibility, compromise, and failure boundaries while preserving separate Product policy, persistence, Contract, dependency, and implementation governance without creating acceptance authority. |
| 1.0.40 | 2026-09-29 | Approved | Synchronized DEC-0005 as Accepted for deterministic Customer login-email comparison, logical uniqueness, collision, lifecycle, concurrency, failure, and domain canonicalization semantics while preserving unresolved Product Decisions 5 and 28 and downstream persistence, API Contract, dependency, and implementation boundaries without claiming implementation completion. |
| 1.0.39 | 2026-09-29 | Approved | Indexed DEC-0005, Customer Login Email Comparison, Uniqueness, and Lifecycle Semantics, as Proposed with deterministic comparison, logical uniqueness, collision, establishment, change, reuse, concurrency, failure, and migration semantics while preserving Product Decisions 5 and 28 and excluding persistence, Contracts, dependencies, and implementation without creating acceptance authority. |
| 1.0.38 | 2026-09-29 | Approved | Synchronized DEC-0004 to Accepted, establishing email as the single initial Customer-facing login identifier while preserving unresolved Product Decision 5, email as lookup input rather than Authentication or recovery proof, and unresolved normalization, persistence, Contracts, recovery, MFA, dependency admission, and implementation. |
| 1.0.37 | 2026-09-29 | Approved | Indexed DEC-0004, Customer Login Identifier Semantics, as Proposed with email only as the proposed single initial Customer-facing login identifier while preserving unresolved Product Decision 5, Product Decision 23, API Contracts, normalization and persistence design, recovery, MFA, dependency admission, and implementation without creating acceptance or implementation authority. |
| 1.0.36 | 2026-09-29 | Approved | Synchronized DEC-0003 to Accepted, establishing an Identity-owned password-based local Customer credential as the single initial credential category with no initial fallback while preserving unresolved Product Decisions 5 and 23, login identifier, password-security configuration, persistence, recovery, MFA, API Contracts, dependency admission, implementation, and external-provider governance without claiming any such approval or completion. |
| 1.0.35 | 2026-09-29 | Approved | Corrected Proposed DEC-0003 to identify Identity as its single accountable owner while preserving its Security Decision classification, required Security and Architecture review authority, unchanged credential decision, Proposed lifecycle, and absence of acceptance or implementation authority. |
| 1.0.34 | 2026-09-29 | Approved | Indexed DEC-0003, Initial Local Customer Credential Mechanism, as Proposed with a password-based local credential as the single initial category and no fallback category, without accepting the decision, resolving Product Decisions 5 or 23, selecting downstream policy or implementation details, admitting dependencies, or claiming implementation authority. |
| 1.0.33 | 2026-09-29 | Approved | Synchronized ADR-0021 to Accepted following completed governance review, establishing Identity-owned local Customer Authentication authority for the initial implementation while preserving Customer and Account business authority, ADR-0019 and ADR-0020 Session boundaries, Product Decisions 5 and 23, future external-provider governance, downstream credential neutrality, and separate DEC-0001 dependency admission without claiming implementation. |
| 1.0.32 | 2026-09-29 | Approved | Indexed ADR-0021, Customer Authentication Authority Strategy, as Proposed without accepting the decision, changing the Approved Architecture, selecting a credential or provider detail, resolving Product Decisions 5 or 23, admitting dependencies, defining API Contracts or persistence, or claiming implementation. |
| 1.0.31 | 2026-09-29 | Approved | Synchronized ADR-0020 to Accepted following completed governance review, selecting Spring Session JDBC backed by the governed application PostgreSQL database for authoritative Identity Session state while preserving ADR-0019 security semantics, ADR-0017 schema and Flyway authority, ADR-0018 persistence boundaries, unresolved unrelated Redis use, and separate DEC-0001 dependency admission without claiming implementation. |
| 1.0.30 | 2026-09-29 | Approved | Indexed ADR-0020, Identity Session Store Strategy, as Proposed without accepting the decision, admitting dependencies, creating Session persistence, introducing Redis, or changing the Approved Architecture and implementation standards. |
| 1.0.29 | 2026-09-28 | Approved | Synchronized ADR-0019 to Accepted following completed governance review and canonical Architecture and Spring synchronization, establishing an Identity-owned authoritative server-side Session with protected browser-cookie credential custody for the initial first-party browser flow while preserving mandatory privileged MFA, unresolved Session storage, Identity Provider and MFA mechanisms, separate service credentials, and DEC-0001-governed dependency admission without claiming implementation. |
| 1.0.28 | 2026-09-28 | Approved | Indexed ADR-0019, Authentication Session and Token Strategy, as Proposed only; the existing Approved Architecture remains unchanged, no Session or token implementation is authorized, no dependency is admitted, and no Session storage technology or Identity Provider is selected. |
| 1.0.27 | 2026-09-26 | Approved | Synchronized ADR-0018 to Accepted following completed governance review, establishing Spring Data JDBC as the repository-wide primary aggregate-persistence mechanism and Spring JdbcClient as a narrowly bounded complementary persistence-Adapter mechanism without adding dependencies or claiming implementation; dependency admission remains a separate DEC-0001-governed change, PostgreSQL 18 remains governed by DEC-0002, ADR-0017 retains schema-strategy authority, and Flyway remains authoritative for migrations. |
| 1.0.26 | 2026-09-25 | Approved | Indexed ADR-0018, Persistence Technology, as Proposed without accepting the decision, authorizing dependency or persistence implementation, or changing the Approved Architecture and persistence standards. |
| 1.0.25 | 2026-09-25 | Approved | Synchronized DEC-0002 to Accepted following completed governance review, establishing PostgreSQL 18 as the governed major-version baseline with maintenance-release flexibility while preserving separate implementation authority, ADR-0017 schema-architecture authority, DEC-0001 build-baseline authority, and all unresolved persistence/infrastructure choices. |
| 1.0.24 | 2026-09-25 | Approved | Indexed DEC-0002, PostgreSQL Release Baseline, as Proposed without accepting the decision, authorizing implementation, or modifying DATABASE.md, POSTGRES.md, or other canonical sources. |
| 1.0.23 | 2026-09-25 | Approved | Synchronized ADR-0017 to Accepted following completed governance review and canonical Architecture synchronization of the PostgreSQL schema-per-owning-Module/Domain strategy. |
| 1.0.22 | 2026-09-25 | Approved | Indexed ADR-0017, PostgreSQL Schema Strategy, as Proposed to correct the missing durable-decision registration without accepting the decision or resolving Architecture Open Decision 13. |
| 1.0.21 | 2026-09-25 | Approved | Synchronized DEC-0001 to Accepted following completed governance and evidence review, establishing the backend Gradle and Spring dependency-management decision without claiming completion of executable build implementation. |
| 1.0.20 | 2026-09-25 | Approved | Indexed DEC-0001, Backend Build Tool and Dependency Management Baseline, as Proposed without authorizing implementation or changing the Approved Architecture baseline. |
| 1.0.19 | 2026-09-25 | Approved | Established the canonical location, filename convention, namespace separation, deterministic numbering, and index-discovery requirements for general non-Architecture `DEC-####` Decision Records without creating or reserving a Decision Record. |
| 1.0.18 | 2026-09-23 | Approved | Added ADR-0016 as Accepted following successful governance review and canonical Architecture synchronization; selected Notifications-only `BNTF` immediately after BCMS to resolve a tied immediate sequencing state without ranking eligible capabilities, preserved Reporting as independently eligible and unresolved, preserved Administration's missing Notifications and Reporting backend invocation Contracts, and left every post-BNTF position unresolved. |
| 1.0.17 | 2026-09-23 | Approved | Added ADR-0015 as Accepted following completed governance review and canonical Architecture synchronization; selected CMS-only `BCMS` immediately after Approved BRET using governed dependency closure, preserved Notifications as independently eligible, separate, unresolved, unranked, and unordered, and left every post-BCMS backend roadmap position unresolved. |
| 1.0.16 | 2026-09-23 | Approved | Added ADR-0014 as Accepted following completed governance review and canonical Architecture synchronization; selected Return-only `BRET` immediately after BPAY with Draft-only authorization, preserved CMS as independently eligible, separate, unresolved, unranked, and unordered, and left every post-BRET backend roadmap position unresolved. |
| 1.0.15 | 2026-09-21 | Approved | Added ADR-0013 as Accepted following Architecture, affected ownership, Security, Testing, and Documentation review and canonical Architecture synchronization; selected Payment-only `BPAY` at `specifications/backend/payment/payment-backend.md` immediately after BSHP, preserved CMS as independently eligible, separate, unresolved, unranked, and unordered, preserved Return's unresolved Approved Payment backend Contract prerequisite, and left every post-BPAY backend roadmap position unresolved. |
| 1.0.14 | 2026-09-21 | Approved | Added ADR-0012 as Accepted following Architecture, affected ownership, Security, Testing, and Documentation review and canonical Architecture synchronization; selected Shipping-and-Fulfilment-only `BSHP` at `specifications/backend/shipping/shipping-backend.md` immediately after BORD, preserved CMS and Payment as independently eligible, separate, unresolved, unranked, and unordered, preserved Return's unresolved Payment backend dependency, and left every post-BSHP backend roadmap position unresolved. |
| 1.0.13 | 2026-09-19 | Approved | Added ADR-0011 as Accepted following Architecture and affected Order, Checkout, Payment, Shipping and Fulfilment, Inventory, Product and Product Catalogue, Pricing, Customer, Identity, Cart, Return, Notifications, Reporting, Administration, Security, Testing, and Documentation review and canonical Architecture synchronization; selected Order-only `BORD` at `specifications/backend/order/order-backend.md` immediately after BCHK while preserving CMS and Payment as independently eligible, separate, unresolved, unranked, and unordered and leaving every post-BORD backend roadmap position unresolved. |
| 1.0.12 | 2026-09-19 | Approved | Added ADR-0010 as Accepted following Architecture and affected Checkout, Cart, Product and Product Catalogue, Pricing, Inventory, Identity, Customer, Category, Search and Discovery, Payment, Order, Shipping and Fulfilment, CMS, Administration, Notifications, and Reporting ownership review and canonical Architecture synchronization; selected Checkout-only `BCHK` at `specifications/backend/checkout/checkout-backend.md` immediately after BSRCH and left CMS independently eligible, separate, unresolved, and unranked with every post-BCHK backend roadmap position unresolved. |
| 1.0.11 | 2026-09-19 | Approved | Added ADR-0009 as Accepted following Architecture and affected Search and Discovery, Product and Product Catalogue, Category, Pricing, Inventory, CMS, Administration, Checkout, Identity, and Customer ownership review and canonical Architecture synchronization; selected Search-and-Discovery-only `BSRCH` at `specifications/backend/search/search-backend.md` immediately after BCAT and left Checkout and CMS independently eligible and unresolved with every post-BSRCH backend roadmap position unresolved. |
| 1.0.10 | 2026-09-19 | Approved | Added ADR-0008 as Accepted following Architecture and affected Category, Product, Search and Discovery, CMS, Administration, Pricing, Inventory, Cart, Checkout, Identity, and Customer ownership review and canonical Architecture synchronization; selected Category-only `BCAT` at `specifications/backend/category/category-backend.md` and established `BEB → BIDN → BCUS → BPRD → BINV → BPRC → BCART → BCAT`, while leaving Search separate, Checkout independently eligible and unresolved, and every post-BCAT backend roadmap position unresolved. |
| 1.0.9 | 2026-09-17 | Approved | Added ADR-0007 as Accepted following Architecture and affected Cart, Category, Checkout, Administration, Product, Inventory, Pricing, Identity, Customer, Search and Discovery, Order, Payment, and Shipping and Fulfilment ownership approval and canonical Architecture synchronization; selected Cart-only `BCART` and established `BEB → BIDN → BCUS → BPRD → BINV → BPRC → BCART`, while leaving Category independently eligible and unresolved and every later backend roadmap position unresolved. |
| 1.0.8 | 2026-09-17 | Approved | Added ADR-0006 as Accepted following Architecture and affected Pricing, Category, Product, Search and Discovery, Cart, Checkout, Identity, Customer, and Inventory ownership approval and canonical Architecture synchronization; the canonical sequence is `BEB → BIDN → BCUS → BPRD → BINV → BPRC`, with BPRC immediately after BINV and every later backend roadmap position unresolved. |
| 1.0.7 | 2026-09-17 | Approved | Added ADR-0005 as Accepted following Architecture and affected Inventory, Product, Pricing, Category, Search and Discovery, Identity, and Customer ownership approval and canonical Architecture synchronization; BINV is the Inventory-only Backend Specification immediately after BPRD, and every later backend roadmap position remains unresolved. |
| 1.0.6 | 2026-09-17 | Approved | Added ADR-0004 as Accepted following Architecture and affected Product, Category, Search and Discovery, Identity, and Customer ownership approval and canonical Architecture synchronization. |
| 1.0.5 | 2026-09-17 | Approved | Added ADR-0003 as Accepted following Architecture and affected Customer/Identity ownership approval and canonical Architecture synchronization. |
| 1.0.4 | 2026-09-17 | Approved | Added ADR-0002 as Accepted following Architecture and affected Identity/Security ownership approval and canonical Architecture synchronization. |
| 1.0.3 | 2026-09-10 | Approved | Updated ADR-0001 to Accepted following Architecture approval and canonical Architecture synchronization. |
| 1.0.2 | 2026-09-10 | Approved | Indexed proposed ADR-0001 for the Backend Specification roadmap. |
| 1.0.1 | 2026-08-12 | Approved | Added the directly relevant Design System reference for material design decisions governed through durable Decision Records. |
| 1.0.0 | 2026-08-12 | Approved | Promoted the repository-wide decision governance and index after final authority, terminology, ADR, decision-record, Product, Architecture, security, data, Payment, Inventory, AI, operational, traceability, and exception-governance validation. |
| 0.1.0 | 2026-08-12 | Draft | Established the initial repository-wide decision governance and index covering material-decision criteria, ADR structure, approval, supersession, traceability, Product, Architecture, security, data, integration, Payment, Inventory, AI, and operational decisions. |
