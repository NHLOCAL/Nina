# Screen-size validation

The emulator matrix checks Android layout behavior for four BOOX display geometries. Pixel resolution and physical pixel density come from manufacturer specifications:

| Profile | Diagonal | Portrait pixels | Physical density | Source |
| --- | --- | --- | --- | --- |
| BOOX Poke5 | 6 inches | 1072 x 1448 | 300 PPI | [Official BOOX specifications](https://shop.boox.com/en-ca/products/poke5) |
| BOOX Page | 7 inches | 1264 x 1680 | 300 PPI | [Official BOOX specifications](https://shop.boox.com/en-au/products/page) |
| BOOX Nova Air2 | 7.8 inches | 1404 x 1872 | 300 PPI | [Official BOOX specifications](https://shop.boox.com/products/novaair2) |
| BOOX Note Air2 | 10.3 inches | 1404 x 1872 | 227 PPI | [Official BOOX specifications](https://shop.boox.com/en-ca/products/noteair2) |

Physical PPI and Android logical DPI are distinct. Android lays out ordinary controls with `dp = pixels * 160 / logicalDpi`; font scale additionally affects text. Setting emulator density to 300 does not establish that a BOOX device uses 300 logical DPI. The matrix varies Page logical density to cover different display-size settings and firmware configurations.

## Reproduce

Build and install the current APK first. With PowerShell 7 and the API 30 emulator online:

```powershell
.\scripts\qa-screen-sizes.ps1 -Serial emulator-5556
```

The script refuses non-emulator serials and verifies `ro.kernel.qemu=1`. It saves original size/density overrides, rotation settings and font scale before changing anything. A `finally` block restores those exact values, including deletion of originally absent settings, and records a post-restore comparison.

The current matrix has 20 scenarios:

- Poke5, Page and Nova Air2 in portrait and landscape at logical DPI 300 and font scale 1
- Note Air2 in portrait and landscape at logical DPI 227 and font scale 1
- Page at font scale 1.5 and 2 in both orientations
- Page at logical DPI 240, 320 and 480 in both orientations
- Page at logical DPI 480 combined with font scale 2 in both orientations

Each passing scenario captures library, settings and typography-dialog screenshots and UI XML. A failed control check preserves that screen's capture and stops navigation for that scenario. Navigation taps use bounds from the current UI tree. Assertions check screenshot resolution/orientation and required Hebrew control labels with positive bounds inside the display. When a reader is requested, the script also checks that the persistent position and book/chapter labels are visible inside the display. These assertions do not prove that every glyph wraps correctly; selected screenshots require visual inspection.

Artifacts are saved under `artifacts/qa/sizes/`. `original-state.json` records the recovery configuration; `results.json` records scenario results, APK SHA256, device API level and restoration evidence. A subset can be repeated with `-Scenario`, using exact IDs from `results.json`.

## Evidence

The first bounded pass on Android 11 / API 30 (`emulator-5556`) completed all 18 scenarios: 17 passed and one failed. It generated 52 screenshots and 52 UI XML files. The library captures use the emulator's empty-library state; settings and typography dialogs use the actual application UI. The tested APK SHA256 was `1129CF0AB4C1EC52006D671A3751B80E5DA7A495858E837DAF8DA187A2D458F6`. Results are retained in [the full matrix report](qa/sizes/results.json). Reports and selected screenshots are committed under `docs`; the complete raw captures remain in the ignored `artifacts` folder and can be regenerated with the script.

The failure was `6in-poke5-landscape-dpi300-font1`: the brand label `נינה` had accessibility bounds `[0,0][0,0]`, and the screenshot showed it covered by the Android navigation strip on the right. The other two base display sizes and every tested Page density/font-scale setting passed the control-bound checks. This failure was a genuine horizontal system-inset issue, rather than a missing legacy page heading.

The application header now consumes the top and horizontal safe-drawing insets. A bounded follow-up passed all three selected scenarios: the affected 6-inch landscape case and the two Page baseline orientations. It produced nine screenshots and nine UI XML files. The original full matrix is preserved separately; it was not repeated. This inset-fix APK SHA256 is `23A400314C8B0B4B48488AB450326F5D94DE8293B69E5764AEBE2C33E640BEA5`, and that APK was installed on both API 30 and API 35 emulators. [Follow-up results](qa/sizes-inset-fix/results.json) retain the control checks and exact restoration proof.

After copy cleanup, explicit variable-font weights and the repository capacity improvements, the same three representative scenarios passed again. [Copy/font follow-up results](qa/sizes-copy-cleanup/results.json) record APK SHA256 `18B81CD2442777739535CF3568932CCDE8D93FCBDBBDC2CD26C72A518168253D`. A subsequent color-only correction made every Material dialog container neutral; its build and lint passed, and one Page portrait scenario passed with exact state restoration. [Palette results](qa/sizes-neutral-palette/results.json) record APK SHA256 `5F65B50F04EFE8F05BAB5F07AE6E3AD643E565F61355DBECCE85DC5BE74876D0`.

The native-screen stress APK SHA256 is `38914111EC5AF9E8D13A0634DA5C6C9B546E8E210E2A6CEA00711D3AAD79B8E4`. Its subsequent source changes at that stage removed redundant introductions from exported reading and notebook HTML. The 42 core and 11 app unit tests, build and lint passed again. Application screen geometry and font settings did not change. Two final native stress cases additionally passed on this exact APK: Page portrait at logical DPI 300 / 200 percent text and Page landscape at DPI 480 / 200 percent text. [Final large-text results](qa/sizes-final-large-text/results.json) preserve the control bounds and exact restoration.

The delivered APK SHA256 is `F3BC5FC1BE559C00392CD5F65B774E1AC10E6B0A3292A2245BC2E22DDB238035`. Later changes redesign only the generated browser report and its export, with 45 core / 11 app unit tests, build and lint passing. Native library/reader/settings geometry and font configuration remain unchanged. The browser report additionally passed responsive, keyboard and chart-label checks; see [acceptance evidence](ACCEPTANCE.md). The complete 18-case native matrix was not rerun for these bounded follow-ups; [test-summary.json](qa/test-summary.json) records the separate gates.

The formerly obscured 6-inch brand is now visible inside the application area, before the right system-navigation strip. Retained captures show [6-inch landscape](screenshots/poke-6-landscape.png), [7-inch portrait](screenshots/page-7-portrait.png), [7-inch landscape](screenshots/page-7-landscape.png), [settings](screenshots/page-7-settings.png), and the [six-font picker](screenshots/page-7-font-picker.png). Portrait/settings/font-picker captures are from the final neutral-palette APK; landscape captures are from the immediately preceding copy/font build.

### Header measurements

Measurements locate the first dark horizontal header divider in the original PNG, then convert pixels to logical dp using that scenario's configured density. They include the status-bar area. Source minimum content-row heights are 44 dp in portrait and 36 dp in compact landscape; large accessibility text can grow the row.

| Page profile, logical DPI 300 | Divider start | Total header including status bar |
| --- | --- | --- |
| Portrait, font scale 1 | 128 px | 68.27 dp |
| Landscape, font scale 1 | 113 px | 60.27 dp |
| Portrait, font scale 2 | 147 px | 78.40 dp |
| Landscape, font scale 2 | 147 px | 78.40 dp |

Per-scenario measurements and brand bounds are retained in [header-measurements.json](qa/sizes/header-measurements.json). The rebuilt APK's [three follow-up measurements](qa/sizes-inset-fix/header-measurements.json) retain the same Page baseline totals, while the corrected 6-inch landscape header is also 60.27 dp including status bar. Native-screen stress captures from APK `38914111...` show [200 percent text](screenshots/page-7-large-text.png) and the [480 DPI / 200 percent typography dialog](screenshots/page-7-large-text-dense-typography.png). Dialog content scrolls when it exceeds the available height, while Save and Cancel remain visible.

### Restored emulator configuration

The script verified exact restoration after the full pass and every bounded follow-up: physical size `1080x2340` with no size override, physical density `440` with no density override, `font_scale=1.0`, `user_rotation=0`, and `accelerometer_rotation=0`. All five post-run values match each run's saved pre-run state; every report has `StateRestoredExactly=true` and an empty restoration-error list. The root's temporary `secure immersive_mode_confirmations` value was separately restored to its original empty string after the full pass and remains empty after the follow-ups.

These simulations do not establish physical BOOX compatibility, E Ink refresh quality, hardware-button behavior or real-device reading performance. They do not verify Google OAuth configuration or ARM hardware execution.

## October 2026 interface refurbishment

See [e-reader redesign verification](qa/ereader-redesign.md) for the current APK and real emulator captures. This record supersedes older interface/header descriptions for the redesigned app; the historical runs below still describe their original APKs. The added 10.3-inch profile uses 227 logical DPI as one simulation setting, not as a confirmed firmware default.
