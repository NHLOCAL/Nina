# Nina visual system

<!-- impeccable:design-schema 1 -->

The built native interface is a Hebrew reading folio: dark ink, neutral paper, readable labels and thin rules. Library and settings use Material 3 controls; reading keeps the page central. The interface is RTL and expresses selection through labels, radio states and icons as well as grayscale tones.

## Typography

Bundled Heebo carries headings, labels, controls and styled native dialogs. FontCatalog supplies its explicit weight variants without a network font provider. The theme uses 24/32 sp medium headlines, 20/28 sp large titles, 17/27 sp large body text, 15/23 sp medium body text, 16/22 sp medium titles and 14/20 sp large labels. Text scales with Android settings. Reading offers six bundled Hebrew/Latin serif and sans serif families, with source licenses.

## Colors

Ink (#202020) anchors text and primary actions; paper (#fcfcfc) is the app background and surface. Quiet text (#595959), rules (#929292) and light dividers (#d5d5d5) separate hierarchy without a hue accent. Primary and secondary containers use #e8e8e8; surface containers range from white through #f6f6f6, #f0f0f0, #eaeaea and #e4e4e4. Error roles are also grayscale, so messages carry their meaning explicitly. Reading pages use white and black.

## Layout

Outer screen margins are generally 24 dp, with tighter 8-16 dp controls inside reader sheets. Four bottom destinations serve library, notebook, statistics and settings; at 720 dp navigation becomes a rail. The compact-height context applies below 500 dp or when width exceeds height. Each screen uses a contextual title/action row with a 48 dp minimum height; Android safe-drawing insets protect content. There is no separate repeated brand header.

The empty library exposes the real import action. Populated libraries provide covers, list and folder views, search, status/format/shelf filtering and sorting. Available artwork and PDF thumbnails use grayscale; typography covers remain the fallback. Reading fills the viewport; center taps open labeled actions, while side taps or assigned hardware keys turn pages. A persisted locator restores the reading position.

## Elevation & Depth

Native surfaces use neutral tonal layers, outlines and dividers. Reader sheets and styled native dialogs dim the surrounding page by 20%. The reader has no decorative gradients, shadows or reading animation.

## Shapes

Controls are predominantly flat: text actions, small icons and flat rails carry the interaction. Visible library choices use 6 dp corners, previews use the 8 dp small shape, reader sheets use 12 dp top corners and native dialogs retain 16 dp corners. The Material scale spans 6-12 dp. Visual compactness is separate from the 48 dp interaction targets.

## Components

Library filter, sort and view choices form a compact wrapping strip with single-line current values and 18 dp icons. Each choice has a 32 dp minimum visible surface inside a 48 dp interaction area. Sorting and view selection use explicit radio-choice dialogs. The notebook book selector lists books with saved annotations plus all books; lists above eight options add normalized Hebrew search. Choice dialogs scroll within 85% of screen height and a 480 dp width cap, with 48 dp selectable rows.

With compact height and font scale above 1.3, library and notebook search/filter tools move into a scrollable collection tools dialog. The toolbar keeps a labeled tools action; notebook export remains accessible. Folder breadcrumbs move into the collection list when needed, preserving room for content.

Settings and reflowable readers share an inline typography workbench. Its sample reflects family, size, weight, line spacing, alignment and margins; the sample text is capped at 72 dp normally or 108 dp for large reading/system type. Font names render in their own family with radio states. Size adjusts in two-sp steps; weight, spacing and margins use flat icon steppers. Alignment and mode use selectable rows. Stepper labels stack below 300 dp or at font scale 1.5; 20 dp icons sit within 48 dp targets.

Reader sheets keep nested settings in one panel stack, with Back returning to the parent and a labeled close action returning to reading. Their wrap-content body scrolls independently of fixed header/footer actions. Width is capped at 720 dp; maximum height is bounded by 78% of the screen or 88% for short screens/large text, with content-specific dp caps. Before font scaling, the root menu height cap is 420 dp normally or 520 dp at font scale 1.5 and above; nested panels use 560 dp. Height calculations multiply these caps by font scale clamped to 1.0-1.35, then apply the screen-fraction limit. Flat action rows use 18-20 dp icons and 48 dp targets. Tool groups reflow to one column for large type or narrow widths. Choices use visible radios and font names in the chosen family. Numeric editors combine a flat rail with icon steppers and text Apply/Cancel actions.

The default reader location row combines current-position text with a flat 4 dp rail and a 14 x 22 dp rectangular handle with 2 dp corners and a fine grip in a 48 dp target, plus 4 dp vertical padding. Tapping the text opens an underlined BasicTextField and confirm/cancel icons. Exact entry becomes two rows below 280 dp or when large type meets width below 480 dp; the resting row also reflows for that large-text case. Drag release previews a location. PDF contrast uses an owned preview capped at 120 dp, or 96 dp on short screens, with explicit application.

PDF cropping edits the actual reading page. Eight rectangular handles frame the retained region; excluded margins are shaded. The page fits above a single row with Apply at the left, Cancel beside it and a tools menu at the right in RTL. Reset, automatic detection and optional one-percent edge adjustments live in that menu. Dragging changes a separate draft, with rotation-aware mapping and no PDF decoding during movement. Apply commits the draft and fits it to the reading viewport; it is unavailable during automatic detection. Cancel or Back preserves the committed crop, zoom, pan and automatic mode; recreation preserves an unapplied draft.

Native text-entry and list dialogs share Heebo, RTL alignment, neutral surfaces and readable wrapping rows. Text fields use a 12 dp outlined edge; dialogs use 16 dp corners, a 640 dp width cap, 64 dp list rows and 48 dp action buttons. This keeps search and annotation dialogs aligned with Compose reader controls.

## Verification

This record describes source implementation, not acceptance results. Compact-revision verification will be recorded in `docs/qa/ui-redesign-verification.md`; evidence in `artifacts/qa/ui-redesign` belongs to the superseded spacious iteration; development screenshots and hierarchy snapshots live in `artifacts/qa`. Older native acceptance observations do not certify this redesign. Source and current QA evidence take precedence over this record. Physical E Ink appearance, refresh behavior and BOOX Page usability remain unverified without the hardware.

## Browser statistics report

The standalone reading report uses a separate Material Design inspired layout for the browser: a primary blue active-time card, four compact summary cards, rounded white surfaces and thin blue comparison bars. Bundled Heebo is embedded as a data font, with its original license carried in the document. No remote font or component service is needed.

Daily, weekly, monthly and annual views use keyboard-operable tabs. Complete Hebrew and Latin labels live in wrapping HTML beside the SVG bars; they are not positioned with SVG text anchors. Tables remain available for precise values, and their horizontal scrolling stays within the table container on narrow screens. Additional author/shelf/tag/format breakdowns use disclosure cards. Printing reveals all periods and restores previously collapsed disclosures afterwards.

The design follows [Material cards](https://m3.material.io/components/cards/overview) and uses the [W3C tabs pattern](https://www.w3.org/WAI/ARIA/apg/patterns/tabs/) for semantics and keyboard behavior. The report remains a static snapshot, with the generation time and time zone visible. It contains no annotation text or marketing subtitles.
