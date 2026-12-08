# DEC-0018 — Initial Catalogue Taxonomy Policy

- **Identifier:** DEC-0018
- **Title:** Initial Catalogue Taxonomy Policy
- **Type:** Product Decision
- **Status:** Accepted
- **Version:** 1.0.0
- **Date:** 2026-10-13
- **Acceptance Date:** 2026-12-08
- **Last Updated:** 2026-12-08
- **Owner:** Product
- **Authoritative:** true, within bounded controlled integration scope
- **Supersedes:** N/A
- **Superseded By:** N/A

## Context and Current Approved Baseline

[`PRODUCT.md` §24 item 2](../../.ai/core/PRODUCT.md) leaves the initial product categories and catalogue taxonomy open. The [Approved Category Domain Specification](../domains/category/category-domain.md) REQ-CAT-010–014 assigns authoritative taxonomy, classification structure and Category-side membership to Category, while expressly leaving initial roots, hierarchy depth, naming, classification and membership policy unresolved. REQ-CAT-017–019 distinguishes navigation eligibility and ordering from Category hierarchy; REQ-CAT-021–028 protects historical meaning and governed reclassification. The [Category Backend Specification](../backend/category/category-backend.md) preserves these boundaries without selecting an initial taxonomy.

The [Approved Product Domain Specification](../domains/product/product-domain.md) REQ-PRD-001–002 assigns Product and Product Variant identity and Product-owned Attributes to Product, separate from Category structure. Search may consume governed classification but cannot become taxonomy authority. CMS may present governed content but cannot redefine Category meaning. These are existing ownership rules, not approval of a launch assortment, Category hierarchy or storefront navigation design.

## Decision Question and Precise Boundary

What initial Category structure and classification policy should govern the fashion catalogue, including roots, hierarchy depth, naming and Product-to-Category membership, while preserving Product-owned identity and Attributes?

This is a Product-owned commercial taxonomy-policy choice. Category owns accepted Category identity, hierarchy, classification and Category-side membership under Approved policy. Product retains Product and Product Variant identity, publication and Product-owned Attributes. **Option A is Accepted for the bounded controlled integration scope.** `PRODUCT.md` §24 item 2 remains open for operational taxonomy selection and other Product policy.

## Alternatives Considered — Not Formally Compared

| Option | Policy-level candidate | Potential benefit | Limitation or trade-off requiring evidence |
| --- | --- | --- | --- |
| A — Shallow taxonomy | Use a limited hierarchy with simple, governed Product-to-Category membership. | May simplify initial merchandising, naming and customer browsing. | May be too coarse for the intended assortment or discovery needs; membership and reclassification ambiguity still need explicit policy. No roots, depth or membership cardinality are selected. |
| B — Structured hierarchy | Use a more explicitly governed multilevel Category hierarchy with defined classification responsibilities. | May express distinct fashion groupings and consistent merchandising relationships. | Adds maintenance and reclassification complexity and may confuse discovery if the structure does not fit actual Product evidence. No levels or names are selected. |
| C — Flexible taxonomy | Permit controlled structural evolution and more flexible classification under explicit governance. | May adapt to assortment change without treating every presentation change as taxonomy truth. | Requires stronger naming, conflict, historical-integrity and ownership controls; flexibility cannot imply automatic classification or unrestricted multiple membership. |

These are structural policy approaches, not proposed launch Category names, a selected hierarchy or an implementation design. Each would need a separately reviewed rule for naming, association, lifecycle and reclassification. The accepted controlled boundary is Option A; deeper hierarchy, launch assortment and operational commercial selection remain pending.

## CATEGORY-B accepted bounded disposition

**Recommendation for accountable review:** adopt Option A for the bounded controlled delivery. One exposed navigation tier of root Categories is sufficient to validate the first customer discovery path. Compared with an initially nested or flexible model, it limits ancestry checks, reassignment and navigation reconciliation. A launch assortment that requires deeper grouping would justify a later extension. This recommendation is confined to controlled scope and is not operational taxonomy acceptance.

| Policy area | Proposed boundary |
| --- | --- |
| Identity and naming | Use stable opaque Category IDs and stable public references independent of mutable labels. Normalize labels and enforce uniqueness within the applicable parent context. CATEGORY-C has one root namespace and no rename command. Its exact rules and limits are in the Draft creation contract. |
| Structure and order | Begin with roots only and one exposed tier when navigation is separately delivered. For an adopted future child capability, require an existing eligible parent in the same taxonomy, prohibit self-parenting and cycles, reject missing/withdrawn required parents, and enforce the adopted shallow depth bound before accepting any placement. Start with roots plus at most one child tier if a future disposition approves that increment. Proposed public order is unsigned UTF-8 ordering of normalized label key, then stable public reference as a tie-break. Ordering affects presentation, not identity. |
| Lifecycle and visibility | Creation establishes a complete root in the non-navigation-eligible `CREATED` outcome. A later explicitly authorized command may enable navigation when current owner requirements are satisfied. The earlier combined-withdrawal proposal would end both new navigation and classification use. The founder authorized the separate navigation-only rule for controlled CATEGORY-D development below. Broad policy adoption is limited to the accepted controlled scope. |
| Classification | When separately contracted, permit zero or one current explicit Category assignment per Product. Unclassified Products retain their independently governed publication and remain discoverable under otherwise eligible unfiltered criteria. Initial Category filtering uses exact direct membership. Defer automatic classification, descendant expansion, bulk mutation, reparenting and hard deletion. Later governed work may allow deeper hierarchy or multiple membership. |
| Authority | Category owns these rules and its persistence. Product retains Product/Variant and publication authority. Search consumes current owner evidence. No Category outcome establishes commercial facts or purchase authority. Adopt bounded action-specific authority for create and exact observation only; future operations need their own effective scope. |

### Illustrative merchandising evidence

Clothing can illustrate T-Shirts, Shirts, Hoodies, Jackets and Jeans; Shoes can illustrate Sneakers, Boots and Sandals; Accessories can illustrate Bags, Hats, Belts and Jewellery. For the first controlled tier these grouping examples are merely a comparison set for merchant review. A later governed hierarchy might place T-Shirts and Jackets under Clothing. There is no adopted root list, taxonomy data or required production seed.

An Apparel Product with its own Size and Colour may be assigned to a commercial Jackets Category. Accessories can be a label whose meaning remains separate from the ProductFamily value. Renaming illustrative `Jackets` to `Outer Jackets` retains identity and reference. In the same parent context, `Jackets` and `  JACKETS  ` collide under the proposed policy. Across future distinct parent contexts, the same display label can remain valid where separate meanings are governed. Unclassified Products retain their existing Product behavior and do not match a Category-specific request. If a later child tier contains Jackets under Clothing, an exact Clothing filter matches only direct Clothing memberships unless an adopted extension explicitly changes that rule. Use synthetic labels in executable qualification.

### Representative assortment assessment

This synthetic comparison set represents plausible discovery tasks for a first fashion catalogue. It is proposed evaluation evidence for Product and accountable merchandising. No launch assortment, seed data or observed customer research is claimed. Size and Colour examples refer to governed Product Attribute contexts under DEC-0019. The labels in the discovery column are illustrative potential assignments.

| Representative Product | Product-owned Variant examples | Option A direct discovery | Qualification question |
| --- | --- | --- | --- |
| Cotton crew-neck tee | Apparel S and M, BLACK | T-Shirts | Can a visitor find a basic top without a dedicated collection? |
| Oxford button-down | Apparel M and L, BLACK | Shirts | Are Shirts and T-Shirts distinct enough for buyers and merchandisers to apply consistently? |
| Fleece zip hoodie | Apparel M and XL, BLACK | Hoodies | Can direct membership preserve the expected result without also assigning a parent? |
| Shell jacket | Apparel S and L, BLACK | Jackets | Can a visitor discover a product without lifestyle or season memberships? |
| Straight-leg jean | Apparel M and L, BLACK | Jeans | Do fit and material remain Product facts instead of taxonomy variants? |
| Court sneaker | Footwear UK 7 and 7.5, BLACK | Sneakers | Can eligible Variant filtering coexist with one Product-side discovery relationship? |
| Ankle boot and slide sandal | Footwear UK 6 and 7, BLACK | Boots and Sandals respectively | Do direct categories resolve common shoe tasks without an inherited Shoes relationship? |
| Canvas tote, cap and pendant | Applicable Accessories One Size configurations | Bags, Hats and Jewellery respectively | Can a commercial Category cross a broad Product Attribute context without changing its Variant rules? |
| Convertible overshirt or unclassified sample | Governed Apparel configurations | One explicit primary assignment when a clear fit exists, or no assignment pending review | Does an ambiguous case stay explainable without silent duplication, inferred assignment or loss of ordinary eligible discovery? |

**Option A evaluation.** Direct root membership supports these common tasks with clear collision, naming and reclassification rules. It keeps Variant facts in Product and permits an otherwise eligible unclassified Product to remain visible in unfiltered discovery. Each root has a stable identity independent of labels and later navigation placement. The distinction between a root and an exposed navigation item lets a newly created root remain hidden until separately authorized. Direct membership also makes exclusions explicit. A future parent label such as Shoes does not automatically match Sneakers or Boots. Cross-cutting edits and ambiguous products need editorial judgment, and broader browse groups may require later hierarchy or merchandising support.

Option B could support predictable umbrella-to-child browsing where assortment volume justifies maintenance of ancestry and reclassification rules. Option C could serve cross-cutting styles, activities or collections but needs explicit overlap, precedence, withdrawal and historical-integrity decisions. For this controlled sample, recommend Option A with one initial exposed tier and zero or one direct current assignment, explicit navigation enablement and withdrawal, deterministic semantic uniqueness, and no automatic or inherited membership. Revisit if attributable assortment or discovery evidence shows broad group browsing or legitimate multiple direct assignments are required. Evaluation does not authorize category creation, classification, navigation, or a storefront rollout.

### Consolidated adoption request

1. **Product and accountable merchandising:** assess the representative assortment and classification evidence and confirm or amend the bounded Option A policy, the first-slice identity/naming/root/state rules, and the retained deferrals. The synthetic assortment above is submitted for accountable assessment of representativeness and suitability. Product and merchandising must record whether it is sufficient for the controlled scope and what further evidence is required for operational selection.
2. **Category, Engineering, Architecture, Security and applicable Administration accountable capacities:** confirm or amend the owner-local [Draft creation and reference contract](../contracts/category/internal-category-creation-and-reference-contract.md), its exact synthetic action bindings and separate read authority, its protection and audit controls, and its real PostgreSQL acceptance. Record the bounded threat model for the new contextual authorization boundary under Security Standards §30, the human implementation review under §37.1, and any independent concurrence required by the applicable controls. Existing assignments, authentication and analogous Product approval confer no Category grant.
3. Record one attributable adoption disposition with scope, conditions and applicable concurrences. When the required evidence and authority are effective, update this record through Accepted status, synchronize the canonical Decision Index and Product §24 item 2 for the bounded adopted scope, and promote the fixed-version internal contract through its lifecycle. Preserve open operational taxonomy, Staff authorization and later discovery contracts. The qualified CATEGORY-C candidate may be accepted and integrated for the controlled write/read slice once the bounded policy and contract are effective and the applicable repository review and merge gates pass.

### Recorded founder Product direction

The project founder agreed to proceed with bounded Option A in the CAT-C-CLOSE-04C instruction. Recorded 2026-12-06. This satisfies the Product direction needed to continue controlled adoption preparation. It is attributable to the founder in the Product capacity.

The agreed direction is a root-first taxonomy, initially one exposed navigation tier, zero or one direct Category per Product, unclassified Products permitted, and stable Category identities. Navigation enablement and withdrawal require explicit governed action. Child Categories are a future governed capability. The founder supports integration of the controlled CATEGORY-C creation and exact reference slice once its governing prerequisites are effective. Operational Staff authorization, public Category endpoints and storefront activation are deferred.

The agreement establishes Product direction only. The accountable merchandising assessment of the representative sample, Category contract approval, Engineering human implementation review, Architecture concurrence and Security disposition of the existing threat assessment and residual risks remain to be recorded. Administration has no workflow or permission mapping in this slice. Record that applicability in the single adoption disposition; substantive Administration approval applies to a later Administration workflow or mapping. Where an independent review is required by an applicable control, record that review separately. This agreement leaves the Proposed policy and Draft contract lifecycle unchanged.

### Historical accountable adoption preparation

**Historical proposed disposition:** This section records the preparation prepared before the 2026-12-08 founder disposition. It proposed isolated CATEGORY-C against the exact Draft internal Category creation and reference contract v0.1.3. The founder's 2026-12-06 Product direction above is attributable. The recommendations and review gates below describe the pre-approval state and are superseded by the final disposition in this record.

The bounded policy is stable opaque identity, root-only creation, normalized root-label uniqueness and navigation disabled at creation. A separate exact observation grant is required for internal reference reads. Replay requires freshly evaluated create authority for the original operation and binding. Category owns the atomic creation, immutable receipt and audit, and committed recovery evidence.

| ID | Capacity | Recommended disposition and evidence status |
| --- | --- | --- |
| CAT-C01 | Product | Carry forward the recorded bounded Option A direction. Record final bounded policy acceptance jointly with the Category owner. |
| CAT-C02 | Accountable merchandising | Confirm that the synthetic sample supports the controlled naming, one-tier direction and zero-or-one direct membership proposal, with unclassified Products permitted. Attributable sample sufficiency assessment is pending. Launch assortment and deeper hierarchy remain open. |
| CAT-C03 | Category | Approve the exact v0.1.3 contract for isolated root creation, observation and replay. Attributable contract approval is pending. |
| CAT-C04 | Architecture | Concur on Category-owned V30, isolated composition, owner-local transactions and the absence of changes to Product, Search, CMS or Administration authority. Attributable concurrence is pending. |
| CAT-C05 | Engineering | Confirm technical suitability using the 1,520-test restored checkpoint and the focused AI review below. Human implementation review and attributable concurrence are pending. Require fresh PR evidence. |
| CAT-C06 | Security | Confirm with conditions after focused human assessment of the T01–T18 controls, isolation, recovery and §27 applicability. Security disposition and reviewer evidence are pending. |
| CAT-C07 | Administration applicability | Record that this slice supplies no Administration workflow, permission or role mapping. Substantive Administration concurrence belongs to a later workflow or mapping. |
| CAT-C08 | Operational activation deferral | Carry forward the recorded deferral of operational Staff authority, public Category endpoints and storefront activation. Preserve deferral of customer navigation and operational merchandising rollout. Controlled adoption grants no operational deployment approval. |

### Final accountable disposition — 2026-12-08

The founder, in the accountable Product capacity, approved the consolidated Security disposition and records the following accepted boundaries:

| Subject | Disposition |
| --- | --- |
| Exact contextual authorization | Accepted |
| Denial before protected persistence | Accepted |
| Immutable successful-operation audit | Accepted |
| Transaction completion and recovery | Accepted |
| Controlled runtime isolation | Accepted |
| Denial telemetry | Deferred to operational activation for the qualified controlled scope |
| Operational issuer and Staff authorization | Deferred |
| Production activation | Not authorized |

The previous human implementation review acknowledgment is recorded as a separate historical review activity. The founder's explicit subsequent Security approval is recorded separately from that acknowledgment. No independent specialist concurrence or additional human review activity is claimed; any mandatory independence or qualification remains preserved where applicable.

The existing T01–T18 assessment in the [creation contract §6](../contracts/category/internal-category-creation-and-reference-contract.md#6-controlled-authorization-threat-model-and-assurance) remains the review basis. Qualification demonstrates exact action-specific authority, denial before persistence, immutable operation and audit rows, confirmed transaction completion and recovery from uncertainty. The normal runtime supplies no operational Category issuer or caller entry point. Successful creation audit and denial handling serve different purposes: immutable successful-operation audit is accepted and verified in disposable PostgreSQL, while denial handling is the closed `DENIED` outcome with no protected lookup or write. No composed denial-event telemetry is evidenced for the isolated candidate. On 2026-12-08 the founder accepted that controlled-scope disposition and deferred denial telemetry to operational activation. Operational telemetry, issuer controls, Staff authorization and deployment remain outside this authorization.

Record one attributable disposition with the reviewer or owner identity, capacities, date, exact versions, scope and conditions. Apply Product §§25 and 38, Decisions §§16–19 and 29, Documentation Standards §8, Security Standards §§27, 30, 37.1 and 40, and AGENTS §§27.3–27.4. The founder appointment permits internal accountable concurrence within applicable authority and competence. The previous human implementation review is acknowledged separately from the subsequent Security approval. AI review supplies technical evidence. Preserve any mandatory independence or qualification imposed by an applicable control or actual branch protection.

### Founder authorization for bounded CATEGORY-D development

On 2026-12-07 the founder expressly authorized controlled development of Product reference evidence, Category assignment, reclassification and unclassification, durable membership history, and root navigation enablement and withdrawal. This is the Category application of the founder's [LEAN-GOVERNANCE-01 disposition](DEC-0050-lean-controlled-development-and-integration.md).

The founder confirmed for this controlled increment that navigation withdrawal preserves existing membership, permits otherwise eligible new classification and remains distinct from retirement. The reviewed Draft contract also excludes the withdrawn root from navigation and Category-aware discovery and defers reinstatement. Product retains independent publication and purchase authority.

On 2026-12-07 the founder accepted DEC-0050 and, as Product Owner, approved independent Product verification of the isolated caller, classification-evidence purpose and exact Product ID before lookup. The permitted evidence is the committed `(ProductId, ProductLifecycle, ProductRevision)` tuple. Carry this authorization into the combined controlled design and qualification after the branch-local synchronization condition is met. Keep the Draft contract and accountable policy, integration and human assurance gates explicit. The authorization does not record CATEGORY-C integration, independent assurance, Category-aware storefront discovery implementation, public rollout or production authorization.

## CATEGORY-C technical qualification

The qualified candidate implements controlled root creation and durable exact reference observation. It prepares canonical identity and labels, persists initial `ROOT / CREATED / revision 1` with navigation eligibility false, and enforces action-specific trusted grants. The Category-owned transaction records immutable creation, operation and audit evidence. Exact authorized replay and transaction recovery preserve the original reference and operation binding.

CAT-C-CLOSE-03-FINAL ran the strict offline Java 21 and Gradle 8.14.8 backend qualification on the candidate based on `9d55d00fbdd9e072854551d0e8cf5bb798b4da0b`. All 1,487 cases passed, including 923 in `test`, 564 in `integrationTest` and 68 Category cases within those totals. There were zero failures, errors or skips. The [Draft creation contract §5](../contracts/category/internal-category-creation-and-reference-contract.md#5-isolation-and-acceptance) records the test inventory, executable artifact identity and the scope of the no-grant evidence.

Against integrated develop `87509de4fa8e6a74d407509ed5a29c19d4369015`, CATEGORY-RESUME-01 passed M01–M10, all 68 preserved Category tests and the strict backend qualification (892 unit/domain/smoke, 31 architecture and 597 PostgreSQL integration, totaling 1,520). There were zero failures, errors or skips. The mandatory dense Price regression, normal-runtime isolation and executable inspection passed. CATEGORY-REVIEW-01 cross-checked the source, patch, archive and retained XML and reported R01–R14 PASS. It was an independent AI technical review. Qualified patch SHA-256: `0b0fb9e33b622f2450a64cfc3d6f03e42eb343738044135a84eb5cafb830fab8`. Executable SHA-256: `aa53688767e60dc89ac9891fc9fe036c916c7009bd74d1795f6a79b885e3e081`.

The bounded Option A policy is Accepted for controlled integration scope. Product classification and navigation are implemented through CATEGORY-D, Category-aware Search through CATEGORY-E, and integrated storefront qualification through CATEGORY-F. These labels identify the completed delivery increments. Hierarchy management and operational Staff authorization remain outside the controlled scope.

## Affected Requirements and Ownership

| Authority | Approved boundary preserved |
| --- | --- |
| Product policy | Product and accountable merchandising authority determine the initial commercial classification policy and launch-assortment fit. |
| Category | Owns Category identity, semantic uniqueness, hierarchy, classification, Category-side membership, lifecycle and historical Category meaning under REQ-CAT-003–014 and 021–028. |
| Product | Owns Product and Product Variant identity, Product-owned Attributes, publication and Product-side association meaning under REQ-PRD-001–002 and applicable Product Requirements. Category membership alone cannot publish or sell a Product. |
| Search and Discovery | Consumes current governed Product and Category evidence for discovery; its index or result is not Category or Product authority. |
| CMS | Presents governed Category-related content where permitted; CMS content or publication does not establish taxonomy or Product truth. |
| Storefront navigation | May consume Category meaning, but navigation grouping, ordering or routes must not be silently equated with Category hierarchy or become its authority. |

The [Search Domain Specification](../domains/search/search-domain.md) and [Search Backend Specification](../backend/search/search-backend.md), and the [CMS Domain Specification](../domains/cms/cms-domain.md) and [CMS Backend Specification](../backend/cms/cms-backend.md), retain their approved consumer and presentation boundaries. Product §24 item 3, covering size, fit, colour, material and other Product Variant or Attribute standards, remains a separate unresolved policy; this record defines none of those standards.

## Comparative Evaluation Criteria

Product-led evaluation must compare customer discovery and comprehensibility; merchandising usability; coherent Category naming and classification quality; ambiguous, missing or conflicting Product membership; hierarchy maintenance; Search discoverability; CMS and navigation implications; safe Category reparenting and Product reclassification; historical references; operational complexity; and reversibility as the assortment changes. It must distinguish an authoritative Category relationship from a navigation or Search Projection and avoid assuming that a broader hierarchy necessarily improves discovery.

## Security and Administration Impact

Category creation, naming, reparenting, reclassification and withdrawal must retain contextual server-side Authorization, default denial, least privilege and proportional Audit Records under [SECURITY-STANDARDS.md](../../.ai/core/SECURITY-STANDARDS.md). Administration coordinates only authorized Domain operations; this record assigns no Role, Permission, approver, workflow or automatic classification authority. [DEC-0012](DEC-0012-administrative-role-permission-matrix.md) remains Proposed and does not grant taxonomy administration access.

## Data Ownership and Classification Integrity

Category remains authoritative for accepted taxonomy and Category-side membership; Product remains authoritative for Product and Variant identity and Product-owned Attributes. An invalid, ambiguous, stale or conflicting association cannot be treated as accepted Category meaning. Reclassification must preserve historical Product and Category meaning rather than silently reinterpret prior commerce records. Effective Category identity, hierarchy, schema, index, Search mapping, event and API policy remain subject to their applicable adoption requirements.

## Compatibility, Migration and Historical Impact

Any eventual taxonomy change must assess existing Products, Category references, Search and CMS Projections, customer-facing links, historical Order meaning and migration reversibility. A changed label or navigation path cannot silently replace stable Category identity or historical Product truth. The isolated candidate qualification includes V30. Effective data migration, rollout and launch assortment remain subject to their applicable approvals.

## Operational and Merchandising Consequences

A shallow structure may be easier to curate but less expressive; a structured hierarchy may improve classification discipline while increasing reparenting and maintenance work; a flexible policy may accommodate assortment evolution while requiring clearer controls and audit. These are hypotheses, not evidenced outcomes. Product and merchandising must assess actual staffing, catalogue maintenance and customer-support implications before selection. No operational workflow, approval chain, service level or rollout schedule is established.

## Evidence Required Before Selection

Product and accountable merchandising owners must provide an attributable intended launch assortment, representative Product and Product Variant examples, customer discovery goals, proposed naming principles and classification use cases. Category and Product owners must review identity, association, lifecycle, historical and Attribute boundaries. Search, CMS and UX must review discovery, presentation and navigation consequences without claiming taxonomy ownership. Operations, Security and affected commercial owners must assess administration, audit, migration and abuse risks. Evidence must distinguish current Approved Requirements from Product proposals, observed catalogue needs and stakeholder approval; no such confirmation is claimed here.

## Open Questions and Acceptance Prerequisites

1. What representative launch assortment and customer discovery evidence should discriminate among the structural alternatives? No initial Category names or roots are chosen here.
2. What hierarchy depth and naming governance, if any, are justified by that evidence? No depth or naming convention is selected.
3. Should a Product have one or multiple Category associations, and is a primary association needed? Neither cardinality nor priority is selected.
4. What policy should govern Category creation, lifecycle, reparenting, reclassification and historical references without changing Product identity or Attributes?
5. Which classification concerns belong to the separate Product Variant and Attribute standards decision under `PRODUCT.md` §24 item 3?
6. Which navigation or Search experiences need Category evidence, and which are presentation choices rather than taxonomy structure?
7. What later Specification, Contract, content and migration reviews would an Accepted policy require? None is authorized by this record.

Formal comparison requires separately governed scope and attributable evidence. Product and accountable merchandising authority lead selection and acceptance review, with Category, Product, Search, CMS, UX, Operations and Security; affected commercial and accessibility reviewers participate where material. Acceptance follows [`PRODUCT.md` §§25 and 38](../../.ai/core/PRODUCT.md) and [`DECISIONS.md` §§8–17 and 29](../../.ai/core/DECISIONS.md), followed by canonical Product synchronization. Implementation remains subject to separate applicable Domain, Contract, Security, Architecture and Engineering gates.

## Explicit Non-Authorizations and Supersession

DEC-0018 supersedes nothing and is superseded by nothing. It accepts the bounded Option A taxonomy policy for controlled integration: root-only initial taxonomy, one exposed navigation tier, stable Category identities, zero-or-one direct Category membership per Product, unclassified Products permitted, explicit navigation enablement and withdrawal, withdrawal preserves membership, and independent Product publication authority. It approves the Category, Product and Search contracts listed below for controlled integration.

It does not close `PRODUCT.md` §24 item 2 for operational taxonomy, change Approved Domain authority for unrelated capabilities, authorize operational Staff permission, claim launch assortment selection or authorize production deployment. The controlled scope is limited to the qualified Category increment and its supporting contracts. Operational activation, live credentials, production data, operational Staff authorization and production release remain excluded.

## References

- [AGENTS.md](../../.ai/core/AGENTS.md), [PRODUCT.md §§24 item 2, 25 and 38](../../.ai/core/PRODUCT.md), [ARCHITECTURE.md §9](../../.ai/core/ARCHITECTURE.md), [DECISIONS.md §§8–17 and 29](../../.ai/core/DECISIONS.md), [GLOSSARY.md](../../.ai/core/GLOSSARY.md), and [DOCUMENTATION-STANDARDS.md](../../.ai/core/DOCUMENTATION-STANDARDS.md) — governance, ownership, terminology and Decision Record conventions.
- [Category Domain REQ-CAT-003–014, 017–019 and 021–031](../domains/category/category-domain.md) and [Category Backend](../backend/category/category-backend.md) — taxonomy, membership, lifecycle and Product boundary.
- [Product Domain REQ-PRD-001–002 and 011–013](../domains/product/product-domain.md) and [Product Backend](../backend/product/product-backend.md) — Product identity, Variant and Attribute authority.
- [Search Domain](../domains/search/search-domain.md) and [Search Backend](../backend/search/search-backend.md) — non-authoritative discovery consumption.
- [CMS Domain](../domains/cms/cms-domain.md) and [CMS Backend](../backend/cms/cms-backend.md) — governed content presentation, not Category authority.
- [DEC-0012](DEC-0012-administrative-role-permission-matrix.md) — Proposed administrative permission decision; no Role assignment or approval chain is inferred.

## Revision History

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 0.1.0 | 2026-10-13 | Proposed | Framed shallow, structured and flexible initial taxonomy alternatives without selecting Category roots, names, depth, membership or launch assortment; preserved Category, Product, Search and CMS authority, Product item 3 as open, and separate evidence, acceptance and implementation gates. |
| 0.2.0 | 2026-12-05 | Proposed | Recommended bounded Option A, supplied illustrative merchandising evidence and prepared one accountable adoption request for the Draft internal creation and reference contract. |
| 0.2.1 | 2026-12-06 | Proposed | Recorded completed CATEGORY-C technical qualification, bounded implementation and outstanding adoption and integration requirements. |
| 0.2.2 | 2026-12-06 | Proposed | Prepared the representative assortment, bounded Option A comparison and consolidated accountable adoption dispositions with draft security assurance. |
| 0.2.3 | 2026-12-06 | Proposed | Recorded the founder’s bounded Option A Product direction and distinguished it from outstanding contract adoption and human review. |
| 0.2.4 | 2026-12-07 | Proposed | Prepared the CAT-C01–CAT-C08 adoption record against the restored qualified checkpoint and proposed a separate navigation withdrawal policy for CATEGORY-D. |
| 0.2.5 | 2026-12-07 | Proposed | Recorded the founder’s bounded CATEGORY-D development authorization and navigation withdrawal disposition. Preserved CATEGORY-C adoption and applicable review gates. |
| 0.2.6 | 2026-12-07 | Proposed | Recorded DEC-0050 acceptance and Product approval of the controlled reference evidence boundary. |
| 1.0.0 | 2026-12-08 | Accepted | Accepted bounded Option A taxonomy policy for controlled integration. Approved Category, Product and Search contracts. Founder acknowledged human implementation review. Denial telemetry assessed not applicable until operational activation. Operational deployment remains excluded. |
