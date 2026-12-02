# Controlled Commercial Product Detail Contract

Draft v0.1.0 is paired with [controlled-commercial-product-detail.openapi.yaml](controlled-commercial-product-detail.openapi.yaml), which governs the HTTP wire contract. The scope is isolated backend composition and acceptance under PRODUCT-03E.3 and the controlled [COM-D01–COM-D10 disposition](../../decisions/DEC-0015-stock-reservation-duration-policy.md). Operational use remains gated.

## Scope and ownership

The additive Variant subresource under the existing v1 Product namespace requires both opaque identifiers. Its placement makes Variant selection explicit and preserves the strict list and detail schemas in the [Initial Product Catalogue Contract](initial-product-catalogue-contract.md). Descriptive content and media remain on the existing Product detail response.

Product owns visibility and exact Variant eligibility. Pricing exports a proven current Base Price observation for the requested subject, including evidence of the committed Pricing operation. Missing, withdrawn and unproven prices support no numeric amount. Inconsistent or unavailable Pricing evidence maps to temporary unavailability without disclosing its cause. This is Base Price Money in ZAR. Tax presentation, discounts, final payable price and guarantees remain outside the controlled scope.

Inventory owns availability through a location-qualified observation bound by the isolated Inventory composition. The client supplies no location. Inventory applies the [controlled reservation contract](../inventory/internal-reservation-and-availability-contract.md) and returns a quantity-free classification. Confirmed zero requires authoritative evidence. Missing Stock, an unqualified location or unknown obligations carry no availability assertion. Regressed time, inconsistent evidence and unavailable observation carry temporary unavailability. Quantity, topology, reservations and audit details remain internal.

## Visibility and consistency

Product checks the exact revision and eligible Variant before invoking the owners. After both observations return, Product authorizes the same candidate again using its existing ordered publication transaction. Success requires the original publication generation and acceptance epoch to remain current. Current minimum publication media are revalidated by Product even though this subresource carries no media. Confirmed loss of visibility is concealed. Uncertainty withholds the complete representation. Serialization takes place after the final Product transaction; a later withdrawal can take effect before delivery.

Pricing and Inventory use separate owner-local transactions. Their observations and the final Product authorization do not make an atomic snapshot, hold Stock, guarantee price or authorize purchase. A valid Product can return partial or entirely unconfirmed commercial observations.

## Exposure and integration

Normal startup conceals this route. Positive acceptance composes the real owners through an isolated test configuration with controlled authority, explicit location policy and trusted test time. No operational price or availability exposure is established. PRODUCT-03F requires separately authorized isolated wiring, exact Variant selection and consumer handling of all commercial states. Tax policy, applicable independent reviews, operational activation and public exposure remain gated.

| Version | Date | Status | Summary |
| --- | --- | --- | --- |
| 0.1.0 | 2026-12-02 | Draft | Defined the isolated commercial detail boundary and preserved operational gates. |
