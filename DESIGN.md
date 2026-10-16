# Nina visual system

<!-- impeccable:design-schema 1 -->

The built native interface is a Hebrew reading folio: dark ink, neutral paper, readable labels and thin rules. Library and settings use Material 3 controls; reading keeps the page central. The interface is RTL and expresses selection through labels, radio states and icons as well as grayscale tones.

## Typography

Bundled Heebo carries headings, labels, controls and styled native dialogs. FontCatalog supplies its explicit weight variants without a network font provider. The theme uses 26/36 sp medium headlines, 32/42 sp large headlines, 20/28 sp large titles, 17/27 sp large body text, 16/25 sp medium body text, 17/26 sp medium titles and 15/22 sp large labels. Text scales with Android settings. Interface letter spacing is zero, preserving natural Hebrew typography. Reading offers six bundled Hebrew/Latin serif and sans serif families, with source licenses.

## Colors

Ink (#181818) anchors text and primary actions; paper (#ffffff) is the app background and surface. Quiet text (#505050), rules (#929292) and light dividers (#d5d5d5) separate hierarchy without a hue accent. Primary and secondary containers use #e8e8e8; surface containers range from white through #f6f6f6, #f0f0f0, #eaeaea and #e4e4e4. Error roles are also grayscale, so messages carry their meaning explicitly. Reading pages use white and black.

## Layout

Outer screen margins are generally 24 dp, with tighter 8-16 dp controls inside reader sheets. Four bottom destinations serve library, notebook, statistics and settings; at 600 dp navigation becomes a labeled 96 dp rail on the right, unless Android text scale is 1.5 or higher. The compact-height context applies below 500 dp or when width exceeds height. Each screen uses a contextual title/action row: 56 dp with 12 dp vertical padding normally, or 48 dp with 2 dp padding in compact height; Android safe-drawing insets protect content. The rail carries the Nina name and four destinations. Main content is centered and capped at 1120 dp for the library and 840 dp for other destinations, keeping text and controls within comfortable reach.

The empty library exposes the real import action. Populated libraries provide covers, list and folder views, search, status/format/shelf filtering and sorting. Available artwork and PDF thumbnails use grayscale; typography covers remain the fallback, with an initial, author, format and an ink spine. The decorative cover is excluded from accessibility semantics; the book name appears once below it. Three columns fit the 7-inch portrait workspace; narrow layouts retain two columns. Library search opens on demand below the heading; workspaces at least 840 dp wide show inline search. The Add action is outlined; the first-import empty state uses a filled primary action. TXT/DOCX reading uses a centered maximum measure of 34 em and wraps long tokens without horizontal overflow; EPUB retains Readium layout and PDF retains the source page. Reading fills the viewport; center taps open labeled actions, while side taps or assigned hardware keys turn pages. A persisted locator restores the reading position. An outlined resume row at the top of the cover grid opens the latest available unfinished book with positive reading progress. Search and filters hide it; compact height and large text reserve the space for the collection itself. The row scrolls with the books.

## Elevation & Depth

Native surfaces use neutral tonal layers, outlines and dividers. Reader sheets and styled native dialogs dim the surrounding page by 20%. The reader has no decorative gradients, shadows or reading animation.

## Shapes

Controls are predominantly flat: text actions, small icons and flat rails carry the interaction. Visible library choices use 6 dp corners, previews use the 8 dp small shape, reader sheets use 12 dp top corners and native dialogs retain 16 dp corners. The Material scale spans 6-12 dp. Visual compactness is separate from the 48 dp interaction targets.

## Components

Library filter, sort and view choices form a compact wrapping strip with single-line current values and 18 dp icons. Each choice has a 36 dp minimum visible surface inside a 48 dp interaction area. Sorting and view selection use explicit radio-choice dialogs. The notebook book selector lists books with saved annotations plus all books; lists above eight options add normalized Hebrew search. Choice dialogs scroll within 85% of screen height and a 480 dp width cap, with 48 dp selectable rows.

With compact height and font scale above 1.3, library and notebook search/filter tools move into a scrollable collection tools dialog. The toolbar keeps a labeled tools action; notebook export remains accessible. Folder breadcrumbs move into the collection list when needed, preserving room for content.

Settings and reflowable readers share an inline typography workbench. Its outlined sample reflects family, size, weight, line spacing, alignment and margins; the sample text is capped at 72 dp normally or 108 dp for large reading/system type. Font names render in their own family with radio states. Size adjusts in two-sp steps; weight, spacing and margins use flat icon steppers. Alignment and mode use selectable rows. Stepper labels stack below 300 dp or at font scale 1.5; 20 dp icons sit within 48 dp targets.

The reader menu separates book-level from page-level actions, following the top bar/bottom panel pattern of dedicated e-readers. A full-width top bar holds a labeled Library action, the book title with the current chapter beneath it, search and a bookmark toggle. The toggle reflects whether the visible page is already marked (filled icon, "הסרת הסימנייה") and removes that bookmark on a second tap instead of adding duplicates. The bottom panel holds, in order: the location row, a full-width location rail that marks the location before the last jump with a gray tick (paper-edged so it reads on both the filled and empty rail, with a "חזרה למיקום הקודם" accessibility action), one quick-adjustment row (font and size for reflowable books, page/width fit for PDF), and an icon-over-label action bar for contents, notes and bookmarks, display and reading controls. PDF promotes margin cropping to that bar. The root menu leaves the page undimmed so rail previews stay readable; the area between the bars closes the menu and is announced as "סגירה וחזרה לקריאה". Every jump records the location it leaves, so the tick always marks the location before the latest jump. Releasing the rail within 20 dp of the tick lands exactly on it; returning is itself a jump, so two locations can be toggled. Nested panels dim the page by 20% and keep a header with Back and a labeled "לקריאה" close action. Their wrap-content body scrolls independently of fixed header/footer actions. The panel width is capped at 720 dp; maximum height is bounded by 78% of the screen or 88% for short screens/large text, with content-specific dp caps. Before font scaling, the root panel height cap is 420 dp normally or 520 dp at font scale 1.5 and above; nested panels use 560 dp. Height calculations multiply these caps by font scale clamped to 1.0-1.35, then apply the screen-fraction limit. The action bar reflows to two rows at font scale 1.5 or when an item would be narrower than 80 dp. Contents open as a panel scrolled to the current section, which carries an ink start bar, bold title and a "כאן" label; nested entries indent by level and keep first-strong text direction with right alignment. Notes and bookmarks filter with a quiet segmented control, show page or percentage location, and offer deletion (bookmarks immediately, notes and highlights after confirmation). PDF text selection opens one sheet with the quoted passage and highlight, note, copy, share and open-in actions on a single level. Search uses the same styled entry dialog in every format, with a labeled diacritics toggle where the engine supports it. Choices use visible radios and font names in the chosen family. Numeric editors combine a flat rail with icon steppers and text Apply/Cancel actions.

The default reader location row combines current-position text with a flat 4 dp rail and a 14 x 22 dp rectangular handle with 2 dp corners and a fine grip in a 48 dp target, plus 4 dp vertical padding. Tapping the text opens an underlined BasicTextField and confirm/cancel icons. Exact entry becomes two rows below 280 dp or when large type meets width below 480 dp; the resting row also reflows for that large-text case. Drag release previews a location. PDF contrast uses an owned preview capped at 120 dp, or 96 dp on short screens, with explicit application.

PDF cropping edits the actual reading page. Eight rectangular handles frame the retained region; excluded margins are shaded. The page fits above a single row with Apply at the left, Cancel beside it and a tools menu at the right in RTL. Reset, automatic detection and optional one-percent edge adjustments live in that menu. Dragging changes a separate draft, with rotation-aware mapping and no PDF decoding during movement. Apply commits the draft and fits it to the reading viewport; it is unavailable during automatic detection. Cancel or Back preserves the committed crop, zoom, pan and automatic mode; recreation preserves an unapplied draft.

Native text-entry and list dialogs share Heebo, RTL alignment, neutral surfaces and readable wrapping rows. Text fields use a 12 dp outlined edge; dialogs use 16 dp corners, a 640 dp width cap, 64 dp list rows and 48 dp action buttons. This keeps search and annotation dialogs aligned with Compose reader controls.

## Verification

The current emulator evidence, APK fingerprint and limitations are recorded in [e-reader redesign verification](docs/qa/ereader-redesign.md). Source and current QA evidence take precedence over earlier redesign notes and screenshots. Physical E Ink refresh quality and BOOX hardware behavior still require device testing.

## Browser statistics report

The standalone reading report uses a separate Material Design inspired layout for the browser: a primary blue active-time card, four compact summary cards, rounded white surfaces and thin blue comparison bars. Bundled Heebo is embedded as a data font, with its original license carried in the document. No remote font or component service is needed.

Daily, weekly, monthly and annual views use keyboard-operable tabs. Complete Hebrew and Latin labels live in wrapping HTML beside the SVG bars; they are not positioned with SVG text anchors. Tables remain available for precise values, and their horizontal scrolling stays within the table container on narrow screens. Additional author/shelf/tag/format breakdowns use disclosure cards. Printing reveals all periods and restores previously collapsed disclosures afterwards.

The design follows [Material cards](https://m3.material.io/components/cards/overview) and uses the [W3C tabs pattern](https://www.w3.org/WAI/ARIA/apg/patterns/tabs/) for semantics and keyboard behavior. The report remains a static snapshot, with the generation time and time zone visible. It contains no annotation text or marketing subtitles.

## Collection and settings hierarchy

Settings use two named groups, 80 dp minimum action rows, 44 dp icon surfaces and wrapping explanatory text. Nested pages retain explicit back navigation. An empty notebook omits the unused search field; saved quotations have an inset paper surface. Book details emphasize opening or resuming the book with a filled action.

Statistics place the selected-period reading time first in an outlined white summary, followed by adaptive metric pairs. Session and active-day counts identify their selected-period scope; started and finished book counts identify their whole-library scope and exclude hidden books. Period/group choices wrap, use visible check marks and strong outlines, and remain operable with large text. Large solid inverted surfaces are avoided on the E Ink dashboard.

## Emulator evidence

The October 2026 refurbishment is checked through real Android emulator screenshots and interactions at e-reader sizes, including 10.3-inch portrait and landscape profiles. See `docs/qa/ereader-redesign.md` for the tested APK, results and hardware limitations.

## Compact books and persistent reading status

Cover tiles retain their original 0.8 aspect ratio normally and 1.12 in compact height, with real artwork fitted within the frame. The title appears once, below the artwork. Title and reading state form one full-width compact text block. The options action is a 28 dp outlined circle in the cover corner, inside a 48 dp touch target. Reading state and percentage share one line; progress appears as percentage text only, with no progress rail below the name. Available authors remain in the cover fallback and the full list/details views.

Reader windows are paper white, including the band beside a display cutout, and page content is inset from the cutout. Every reading engine reserves a permanent white strip below its content rather than drawing over the page. The strip has a 28 dp minimum height, 12 sp bundled Heebo labels, 4 dp vertical padding and a one-pixel top rule. It grows for Android text scaling. PDF shows current/total physical pages; EPUB and text show reading percentage. EPUB chapter names come from the current locator or matching contents link; DOCX uses the most recent actual heading at the visible passage. When no chapter is available, the book name supplies context. Numeric text is explicitly LTR, the contextual label follows RTL and truncates within the remaining width. Status text changes only as its value changes, without animation.

Reader menus use a full-window ComponentDialog layer whose geometry, cutout mode and disabled entry animation are set before it is attached; Compose places the top bar and bottom panel inside it and applies cutout and keyboard insets. This prevents the initial top-of-screen flash while preserving nested Back navigation. Library action sheets also withhold their content until their position anchor exists. First visible native frames are verified against the actual visible display bottom across three consecutive openings, rather than only against the panel parent.
