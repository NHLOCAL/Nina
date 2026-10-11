# UI redesign research and decisions

Recorded: 2026-10-11. Scope: Nina's Hebrew RTL Android interface, with priority on reading controls and BOOX E Ink use.

This record describes research applied to the current compact revision after feedback rejected oversized controls. It records source decisions, not device acceptance. Compact visual elements retain 48 dp interaction targets.

## Comparative research

| Official source | Observed pattern | Decision for Nina |
| --- | --- | --- |
| [Kobo text appearance](https://help.kobo.com/hc/en-us/articles/360017639913-Adjust-font-size-and-change-the-font-style-on-your-Kobo-eReader) | Center tap reveals reading controls; font, size, spacing, margins and justification share a lower panel | Group appearance controls and expose their current values together |
| [Kindle text display](https://digprjsurvey.amazon.com/csad/help/node/T5Y94BzSCGwm0vd75W) | Appearance options have separate font and layout groups; size and weight support both sliders and plus/minus controls | Give precise changes a direct button alternative and separate frequent controls from secondary adjustments |
| [KOReader user guide](https://koreader.rocks/user_guide/) | General tools and document formatting occupy distinct menus; predominantly black-and-white UI avoids the flashing and ghosting associated with gradients and gray shades | Use clear grouping, strong outlines and explicit selected states; avoid decorative motion |
| [BOOX NeoReader floating toolbar](https://booxsupport.zendesk.com/hc/en-us/articles/10701491126548-Floating-Toolbar) | Center tap opens the main menu; a customizable toolbar provides quick access to functions | Keep common reading actions directly reachable in Nina's menu without adding another persistent toolbar |
| [Adobe Acrobat for Android crop](https://helpx.adobe.com/acrobat/mobile/organize-pdfs/crop-pages.html) | Direct selection handles on the PDF; Reset undoes crop settings and Save confirms them | Full-page frame and rectangular handles, explicit Reset/Cancel/Apply, and view settings staged until Apply |
| [ReadEra](https://readera.org/) | Reading progress and page navigation accompany quick access to contents, bookmarks, quotations and notes | Keep location visible and make saved reading material easy to browse |
| [Android Compose accessibility defaults](https://developer.android.com/develop/ui/compose/accessibility/api-defaults) | Interactive targets are at least 48dp; selection can belong to the whole row through selectable/toggleable, with the child control's callback null | Make choice rows one semantic interaction with a visible selected state |
| [Android scalable content](https://developer.android.com/develop/ui/compose/accessibility/scalable-content) | Reflow avoids two-dimensional panning; non-gesture alternatives and tests at different scales remain necessary | Reflow dense controls and allow taller panels at large text sizes and short screen heights |

These sources establish interaction patterns, not proof that another reader's complete interface suits Hebrew or Nina's target hardware. The implementation choices below are our application of those patterns.

The Adobe precedent concerns interaction only: its document-editing and subscription product differs from Nina's reader-view cropping. Nina stores a view setting and leaves the source PDF unchanged. Validation evidence is recorded separately in the verification document.

## Library and component decision

Retain Jetpack Compose and Material 3, including their native semantics, focus behavior and platform integration. The redesign changes shared controls, layout, hierarchy and styling rather than introducing a replacement UI library or changing reading engines.

Use neutral paper/ink tokens, flat text actions, 18-20 dp action icons and flat rails. Preserve labels, radio semantics and 48 dp interaction targets without making every control a large outlined tile. Generic Material dynamic color, expressive animation and Roboto defaults do not override Nina's E Ink and Hebrew requirements. Keep API usage compatible with the pinned Compose BOM.

## Implemented source mapping

Paths below are relative to `app/src/main/java/org/nina/app/`.

| Source | Research decision reflected in current code |
| --- | --- |
| [ui/NinaTheme.kt](../../app/src/main/java/org/nina/app/ui/NinaTheme.kt) | Neutral paper/ink tokens, stronger control boundaries and a consistent shape and typography system |
| [ui/NinaControls.kt](../../app/src/main/java/org/nina/app/ui/NinaControls.kt) | Shared searchable 48 dp radio rows, flat icon steppers that reflow, and NinaSlider with a 4 dp flat rail and a 14 x 22 dp rectangular handle |
| [ui/NinaApp.kt](../../app/src/main/java/org/nina/app/ui/NinaApp.kt) | Compact wrapping choice strip: 32 dp visible surfaces, 18 dp icons and 48 dp targets; shared sort/view chooser and grouped filtering |
| [ui/DetailScreens.kt](../../app/src/main/java/org/nina/app/ui/DetailScreens.kt) | Notebook book filtering uses the same searchable chooser |
| [ui/ReadingAppearanceControls.kt](../../app/src/main/java/org/nina/app/ui/ReadingAppearanceControls.kt) | Bounded Hebrew preview (72 dp text cap, 108 dp with large type), font names in their actual family, flat size steps and expandable layout choices |
| [TextReaderActivity.kt](../../app/src/main/java/org/nina/app/TextReaderActivity.kt), [reader/EpubReaderActivity.kt](../../app/src/main/java/org/nina/app/reader/EpubReaderActivity.kt), [ui/UtilityScreens.kt](../../app/src/main/java/org/nina/app/ui/UtilityScreens.kt) | Reuse the same appearance controls in reflowable readers and Settings |
| [reader/ReaderSheets.kt](../../app/src/main/java/org/nina/app/reader/ReaderSheets.kt) | Flat 48 dp action rows; radio choices; flat location rail with on-demand underlined exact entry; narrow/large-text reflow and fixed return header |
| [reader/TrackedReaderActivity.kt](../../app/src/main/java/org/nina/app/reader/TrackedReaderActivity.kt) | Wrap-content panels with adaptive maximum height, nested Back behavior, text Apply/Cancel actions, saved-mark filters and grouped input settings |
| [reader/PdfReaderActivity.kt](../../app/src/main/java/org/nina/app/reader/PdfReaderActivity.kt), [reader/PdfPageView.kt](../../app/src/main/java/org/nina/app/reader/PdfPageView.kt), [reader/PdfCropToolbar.kt](../../app/src/main/java/org/nina/app/reader/PdfCropToolbar.kt) | Crop directly on the reading page with eight rectangular handles and a compact toolbar; separate draft, explicit Apply/Cancel and rotation-aware drag; contrast retains a 120 dp preview (96 dp on short screens) and the shared flat rail |
| [ui/ReaderInputSettings.kt](../../app/src/main/java/org/nina/app/ui/ReaderInputSettings.kt) | Hardware-button and refresh-mode choices reuse the shared selection dialog |

## Installed skill provenance

- Skill: `material-3`, manifest version `1.1.1`, by Ivan Morgillo
- Source: [hamen/material-3-skill](https://github.com/hamen/material-3-skill), directory `skills/material-3`
- Exact revision: [`14385f2bf3804d8779f8b4db2604211f1e70b4c1`](https://github.com/hamen/material-3-skill/tree/14385f2bf3804d8779f8b4db2604211f1e70b4c1/skills/material-3)
- License: [MIT](https://github.com/hamen/material-3-skill/blob/14385f2bf3804d8779f8b4db2604211f1e70b4c1/LICENSE), retained in the installed directory
- Installed at: `C:\Users\me\.codex\skills\material-3`
- Review covered the entry point, package tree, relevant reference sections and executable/network instruction scan. The selected skill directory contains Markdown references and an inert plugin manifest, with no executable scripts
- Installed using the existing system `skill-installer` helper with the revision pinned. Archive download returned HTTP 418, which may relate to Netfree filtering; the helper's Git method succeeded without disabling TLS verification
- All seven installed Markdown files matched the reviewed revision after normalizing Git's Windows line endings
- The skill informs component structure, tokens and adaptive layout. Its generic motion, color and font defaults are subordinate to Nina's requirements

## Evidence boundary

The source mapping was checked against the working implementation. It does not establish successful builds, passing instrumentation, TalkBack behavior or physical E Ink quality. Emulator checks and hardware acceptance must be reported separately with their actual results. Physical BOOX appearance, refresh behavior and button ergonomics still require device verification.
