# KIRO Instruction: Brandable Storefront Design System

## Mission

Develop the storefront as a polished, production-minded fashion commerce experience whose visual identity can be changed centrally for each customer. A new customer should be brandable by supplying approved configuration and assets, not by editing page components, templates, or scattered stylesheets.

Treat this as a design-system and white-label readiness brief, not approval to silently change Product scope or Architecture. Before implementation, read `.ai/core/AGENTS.md`, `.ai/core/DESIGN-SYSTEM.md`, `.ai/frontend/UI.md`, `specifications/decisions/DEC-0034-final-brand-name-visual-identity.md`, and the relevant Storefront specifications. Follow their authority and unresolved-decision requirements.

## Scope And Governance

- The desired business direction is a SaaS storefront that can serve independently branded stores. The current Version 1 business requirements explicitly defer multi-tenant SaaS. Do not claim that runtime tenant resolution, tenant data isolation, custom domains, or SaaS operations are delivered unless Product and Architecture first approve the scope and required decisions/specifications.
- Build toward a clear branding boundary: centralize the active store's visual configuration now where compatible with approved scope, and keep the design-system API capable of a future tenant-specific configuration source. Do not invent tenant selection, persistence, or authorization behavior.
- The final product brand and exact canonical design values are unresolved. Treat the visual guidance below as a design direction, not an accepted brand decision. Surface decisions requiring Product, Design, Architecture, Legal, or accessibility review before making them canonical.
- Do not reuse the sample brand name, logo, product photography, campaign image, or exact page composition from the references. They are inspiration only. Use original or properly licensed assets and record their provenance.

## Visual Direction

### Art direction

Make a refined, contemporary menswear storefront: quiet luxury, editorial but practical, and confident without looking exclusive or intimidating. Use the first reference as the main visual reference: warm white page, restrained black/charcoal interface, a large studio product image, tidy product options, a row of recommendations, one immersive lifestyle campaign, and a compact multi-column footer. Use the second reference for mobile information hierarchy: compact header, search access, image-led product tiles, and product detail content that keeps the image and purchase action prominent. The references should be recognizable in the composition and mood, but do not trace their pixel layout, reuse their brand, or use their product imagery. Adapt the campaign and merchandising to the actual catalogue; do not assume golf or furniture products.

The result should feel like a well-composed fashion editorial laid out as a usable store, not a generic ecommerce template and not a marketing-only landing page. Let product photography do most of the expressive work. Keep controls, prices, labels, and commerce states crisp and quiet. Avoid gradients, decorative blobs, heavy shadows, glass effects, oversized rounded cards, and ornamental animation.

### Provisional visual tokens

Use the following values as a concrete first-pass preview theme so the implementation has a clear visual target. They are proposals inspired by the references, not approved canonical product-brand values. Keep every value in the central theme configuration so Product/Design can approve or replace it without editing components.

| Semantic role | Provisional value | Use |
| --- | --- | --- |
| Page canvas | `#F2F1ED` | Warm light neutral around the main content. |
| Main surface | `#FBFAF7` | Store content, header, and footer surfaces. |
| Raised surface | `#FFFFFF` | Inputs and small, necessary control surfaces. |
| Primary text | `#20231F` | Headings, body copy, and important labels. |
| Secondary text | `#6D706A` | Supporting descriptions and metadata. |
| Subtle border | `#DEDDD6` | Dividers, input edges, and quiet outlines. |
| Primary accent | `#28352E` | Main actions, selected controls, and small brand emphasis. |
| Accent hover | `#39483F` | Hover/pressed treatment for primary actions. |
| On-accent text | `#FFFFFF` | Text and icons on the primary accent. |
| Soft accent surface | `#E8E9E2` | Quiet selected states and low-emphasis highlights. |

Check all actual text/background pairings against WCAG 2.2 AA and adjust the values if needed; do not assume the sample values pass every use. Success, warning, error, and informational colors are separate semantic status tokens, never substitutes for the brand accent. Use a restrained radius of about 4px for controls and product media; use spacing and alignment, not pill-shaped containers, to create polish. Use little or no shadow except where a real overlay needs separation.

### Provisional typography

Use `Manrope` as the initial sans-serif family for headings, body, navigation, and controls, with a robust system sans-serif fallback. This matches the clean, modern sans-serif character in the desktop reference. Keep font family, weights, and type styles centrally configurable. Use a restrained hierarchy: a strong but not oversized product/page heading, clear section headings, highly readable product descriptions and labels, and compact metadata. Avoid a decorative serif or multiple competing display faces. Before release, verify font licence, language coverage, loading performance, and fallback rendering; self-host only approved font files.

### Desktop composition

At a wide desktop viewport, center the store in a content area with a maximum width around 1360px and generous 40-56px side gutters. Use the warm page canvas around a near-white store surface. The page should read as one composed storefront, not a stack of floating cards.

1. **Header:** Use a quiet, roughly 72px-tall header. Place the configurable wordmark at left, primary category links across the middle, and search, wishlist, account, and cart actions at right. Align everything to the same content grid. Use a fine bottom divider, no oversized navigation bar, and accessible names/tooltips for icon-only controls. Keep the header compact and consistent across store pages.
2. **Featured product/detail region:** Start with a two-column layout, approximately 56% media and 44% product information, with a 28-36px gap. The main product image is a large, clean 4:5 portrait with a pale studio/background treatment and predictable crop; provide gallery controls only when multiple real images exist. Align the details near the top: small availability/new label when supported by data, product name, authoritative current price, concise description, color swatches, size choices, and a full-width dark-green primary Add to cart action. Put the wishlist action beside or immediately below it. Group shipping/returns/payment reassurance beneath the action only when the corresponding information is real and approved. Do not fabricate urgency, stock, delivery promises, or security claims.
3. **Recommendations:** Follow with a clear section heading and a compact horizontal row of five product tiles at wide desktop widths. Each tile has a consistent 4:5 image, optional real badge, product name, current price, and color dots only when useful. Use subtle image surfaces, no heavy card frames, and small wishlist controls only if the feature works. Provide clear carousel controls when the row actually scrolls; do not show decorative nonfunctional arrows.
4. **Lifestyle campaign:** Add one wide, approximately 2.5:1 campaign banner after recommendations. Use a real, licensed fashion/lifestyle image relevant to the catalogue, with the subject/product visible rather than an abstract background. Place a short eyebrow, a concise campaign headline, one supporting line, and a high-contrast CTA on the less busy side of the image. Use only a restrained dark overlay if needed to keep text readable. Do not use the reference golf image unless golf is genuinely part of the store's catalogue.
5. **Footer:** Use a near-white footer with four aligned desktop groups: brand mark/tagline, Shop links, Customer Care links, and a clearly labelled newsletter form. Add a quiet bottom row for copyright and policy links. Keep the form functional, labelled, and responsive; do not use placeholder text as its only label.

On category/listing pages, retain the same header, typography, palette, footer, and image treatment. Place the page title and any real category description first, then accessible filter/sort controls and a clean product grid. On product detail pages, use the featured product layout above and keep recommendations and campaign content secondary to the product decision.

### Mobile composition

At narrow widths, use 16-20px side gutters and preserve the same identity rather than shrinking the desktop layout. Reorder content, do not hide essential commerce details.

1. Use a compact header with menu/search access, centered or left-aligned wordmark, and cart/account actions as space permits. Search must remain easy to reach. Use an expandable navigation pattern that works by keyboard and touch.
2. On product detail, show the main 4:5 product image first and near full content width, then product name, price, description, color selection, size selection, and purchase action in that order. Keep variant controls large enough to tap, labelled, and visually explicit. A sticky bottom Add to cart bar is acceptable only if it never obscures content, form errors, browser safe areas, or keyboard focus.
3. On listing and recommendation rows, show two product tiles per row or a clearly operable horizontal carousel; never compress five desktop tiles into unreadable columns. Keep product names and prices visible without hover.
4. Crop the campaign banner responsively: retain the subject and focal product, move text into a legible area or below the image when necessary, and keep the CTA visible. Do not simply crop away the content that explains the campaign.
5. Stack footer groups in a clear order with collapsible groups only if their controls are accessible and useful. Keep newsletter labels, legal links, and customer-care destinations available.

Use concise, credible copy. Product identity, price, variant choice, availability, and primary purchase action must remain easy to scan. Do not invent ratings, discounts, stock claims, delivery estimates, or customer proof.

## Central Branding Model

Inspect the existing Angular architecture and choose one canonical, documented source for brand configuration. Do not scatter per-brand overrides through component CSS or duplicate token values in pages. The chosen source should support typed validation, safe defaults, and an explicit fallback when optional values or assets are missing.

Keep semantic design tokens separate from brand-specific raw values. Components should consume semantic roles such as page surface, raised surface, primary text, muted text, border, accent action, focus ring, and feedback states. Central configuration should cover, where supported by approved design decisions:

- Brand display name, wordmark/logo variants, favicon, and approved brand assets.
- Color roles and accessible interaction/state variants.
- Typography families and a small set of semantic type styles.
- Spacing, content widths, corner treatment, borders, elevation, and motion preferences.
- Storefront-specific asset selections and other visual options that do not alter business behavior.

Expose configuration through a single theme boundary and map it to semantic CSS custom properties or the repository's approved equivalent. Components must use those tokens rather than hard-coded brand colors, font declarations, or customer-specific selectors. Keep global styles limited to genuine foundations; scope component styles appropriately. Do not introduce a styling framework or token platform without checking repository governance first.

Make a branding change an operations/content task with a clear, documented input surface. Identify which values are static build-time configuration and which would require runtime tenant resolution; do not imply that changing a file alone supports safe live per-tenant branding. Keep brand configuration separate from catalogue, price, inventory, payment, authorization, and other domain truth.

## Storefront And Responsive Behavior

- Treat the desktop and mobile compositions above as the target, then adapt fluidly for intermediate widths. Avoid horizontal page overflow and abrupt layout jumps. At tablet widths, reduce grid columns and gutters before reducing readable type sizes.
- Product listing and recommendation items should be image-led and scannable, with name and current price visible. Swatches and size controls must expose their meaning and selected/unavailable state without relying on color alone.
- Use consistent, intentional navigation and recognizable search, account, wishlist, and cart affordances. Icon-only controls need accessible names and visible focus.
- Preserve meaningful loading, empty, error, disabled, and success states. Success must reflect confirmed application state, not merely a submitted action.
- Use supplied or approved real product/lifestyle imagery with appropriate crop behavior, responsive sizing, alt text, and loading strategy. Never use a broken-image placeholder as final design content.
- Respect reduced-motion preferences. Motion, if used, should be restrained and support hierarchy or feedback rather than delay shopping.
- Meet the repository's WCAG 2.2 AA target, including keyboard operation, visible focus, contrast, semantic structure, and reflow at small viewports and enlarged text.

## Work Sequence

1. Inspect the existing storefront, shared components, styles, tests, and governing specifications. Summarize the current design/styling ownership and any conflicts with this brief.
2. Propose the smallest viable semantic token and brand-configuration model, identify its canonical source and loading boundary, and distinguish implemented single-brand configuration from future tenant-runtime work. Ask for approval where governance requires it.
3. Implement the approved storefront design incrementally, reusing existing components and preserving current domain behavior and public contracts. Keep unrelated work out of scope.
4. Document how to replace a store's approved brand values and assets, how defaults and invalid values behave, and which actions still require code or governance changes.
5. Validate at representative mobile and desktop widths, including keyboard/focus use, zoom/reflow, and at least one alternate illustrative theme configuration where repository scope permits. Mark sample themes as non-canonical until formally approved.

## Acceptance Criteria

- The storefront has a coherent, premium fashion-commerce visual language informed by the references without copying their identity or assets.
- Brand-specific styling is owned in one documented configuration/token boundary; changing supported brand values does not require editing individual storefront components or templates.
- A second illustrative configuration demonstrates that colors, typography, logo/assets, and key stylistic choices change consistently across the storefront. It is clearly labelled as a test/example, not an approved customer brand.
- Missing or invalid optional theme values fall back predictably without making controls unreadable or inaccessible.
- The storefront remains usable and visually coherent on mobile and desktop, with no brand-driven loss of semantic meaning, responsive behavior, accessibility, or commerce state accuracy.
- Existing business behavior and authoritative domain boundaries are unchanged.
- No unapproved SaaS capability is represented as complete. Any gap between the desired SaaS model and current Product/Architecture decisions is reported with the exact approval or specification work needed.
- Relevant tests, build checks, and accessibility/responsive checks pass, and the final report names what was verified and what remains deferred.

## Do Not

- Do not hard-code a customer identity into shared components or create one-off CSS branches per customer.
- Do not treat screenshots, this brief, Storybook examples, or provisional theme fixtures as canonical brand approval.
- Do not copy reference logos, text, product photography, exact layouts, or third-party assets without rights.
- Do not let a theme control pricing, stock, payment outcomes, permissions, legal policy, or other business truth.
- Do not claim multi-tenant SaaS readiness from visual theming alone; report remaining platform work.
