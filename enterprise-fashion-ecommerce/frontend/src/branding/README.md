# Storefront branding preview

`storefront-theme.css` is the shared, build-time visual configuration. The palettes are provisional under DEC-0034. Update the default semantic values there, and point `--store-editorial-image` at an approved local replacement to update the editorial panel. An omitted image token falls back to the soft surface. An unknown preview theme uses the default palette. Review any token changes for contrast in context. The default font stack prefers a locally available Manrope and falls back to system sans-serif. This preview bundles no font file and requests no external font.

To compare the illustrative Studio palette in a running preview, set `document.documentElement.dataset.storefrontTheme = 'studio'` in DevTools. Remove the attribute to restore the default. This is a local presentation setting. The app provides no tenant lookup, persistence or remote theme input. The neutral “Storefront” label remains the current navigation text while brand naming is unresolved.

`storefront-editorial.webp` is original generated editorial artwork created for this preview and resized for delivery. It contains no catalogue data and is decorative. Product photography and alternative text continue to come from the existing Product representation. The two design references informed the palette and layout. Their imagery and identity are outside the shipped assets.

## New components

Every storefront route already renders inside the shared shell. Native headings, links, labels, buttons, inputs, selects and textareas inherit the theme without an Angular provider or a stylesheet import. A native submit button gets the primary treatment by default. Use `store-action` for another deliberate primary action, `store-panel` for a grouped surface, `store-actions` for a wrapping action row and `store-muted` for supporting text. Keep semantic HTML and native states. These styles reflect disabled or invalid state without changing what the component allows.

Keep feature styles focused on its layout and behavior. Reference semantic tokens for spacing, surface, typography or focus when a local rule is needed. Build both the normal and Search qualification compositions when changing shared styles.
