# Typography and reader fonts

The interface uses Heebo, a Hebrew and Latin sans serif font. It is bundled locally and applied to all Material typography roles and native application dialogs. Compose registers explicit regular, medium, semibold and bold weights from the variable Heebo file. Readers remain independent of Google font providers and network availability.

The selection follows Android's guidance on bundled `res/font` families, explicit font weights, consistent typography roles and scalable `sp` text. It is a design choice for Nina, not a claim that Android prescribes one particular Hebrew font.

Sources: [Android Compose fonts](https://developer.android.com/develop/ui/compose/text/fonts), [Material typography](https://m3.material.io/styles/typography/overview), [Heebo](https://fonts.google.com/specimen/Heebo).

Reader selection offers three serif families (David Libre, Frank Ruhl Libre and Noto Serif Hebrew) and three sans serif families (Heebo, Assistant and Noto Sans Hebrew), with a Hebrew preview containing marks, Latin text and numbers. The six font files and their SIL Open Font License 1.1 texts are bundled in `app/src/main/assets/fonts/` and `app/src/main/assets/fonts/licenses/`; source copies are in `docs/fonts/`. David Libre is the default reading face; Heebo is the interface face. EPUB uses Readium's font-face registration; TXT and DOCX use local web font definitions. PDF preserves the source's fixed glyphs and has display contrast controls instead of font substitution.

Library headings and controls use the interface font. Font selection for a book affects reading content, not interface navigation. Previously saved generic `serif` and `sans-serif` preferences resolve to the bundled defaults.

The application header is a short brand row. Landscape adds the current context to that row and removes the repeated page heading. Its normal font-scale content height is 36 dp in landscape and 44 dp in portrait, excluding Android's status inset; a back action or enlarged text can legitimately increase it to preserve usable targets and text.
