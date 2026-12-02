# Accessibility audit

**Scope:** the whole `ui/` tree (screens, components, theme) against the six audit areas: content descriptions, touch targets, contrast, headings & semantics, dynamic font scale, and TalkBack order pitfalls. Everything in this document reflects the state of `develop` on the day of the audit, with the fixes listed applied on `feature/accessibility-audit`.

**Method:** every `Icon(`, `IconButton`, `Button`, `Card(onClick=)` and `Surface(onClick=)` was read in context; every modifier chain on a clickable was checked for a size override; the Material 3 1.3.1 bytecode for `IconButton` and clickable `Surface` was disassembled to confirm how a caller-supplied `Modifier.size(...)` interacts with `minimumInteractiveComponentSize`; every WCAG ratio quoted below was computed with the sRGB relative-luminance formula against the real backdrop the element sits on (including the 12% status-chip container blend). No tooling beyond Compose APIs and a calculator was used or needed.

The one rule that constrained fixes: nothing in this branch may change the pixels a Roborazzi baseline captures unless the baseline is re-recorded in the same branch. Areas 4 and 6 fixes are semantics-only and cannot change pixels; the touch-target and contrast fixes that did change pixels on captured surfaces are called out in §8.

---

## 1. Content descriptions

**Checked:** all 96 `Icon(...)` calls under `ui/`, plus every `AsyncImage`, `painterResource` image, `IconButton`, `FAB`, `Card(onClick=)` and `Surface(onClick=)`.

**Found:** the tree is already in good shape — 93 of the 96 icons carry a `contentDescription` or sit inside a button whose visible text labels the row. The three without one are correct by the "decorative + visible sibling text" rule:

- `LandDetailScreen`'s PDF glyph and `LandListScreen`'s Add glyph are the leading icons of a `DropdownMenuItem` and a `Button` that both show their own text.
- `RegistrySection`'s `ExposedDropdownMenuDefaults.TrailingIcon` is the chevron of a field the field's own label describes.
- The service notification icon (`WalkTrackService`) is not a Compose surface.

`null` + labelled-by-sibling is used exactly where it should be: the speed-dial pills, the FAB icons behind an explicit `semantics { contentDescription = ... }` (AddSpeedDial and the owners FAB do this deliberately, with comments), and the empty-state illustrations beside headline text.

**Fixed:** nothing — no missing label found.

**Deliberately left:** the camera screen's `Color.White` reticle/shutter and `Color.Black` shutter glyph (see §3) are content-free by design and sit over the live camera feed, not the theme.

## 2. Touch target size

**Checked:** every clickable's modifier chain for a `size(...)` override, plus the custom-sized clickables (`MapControl`, `NudgeButton`, the corner picker's source buttons, the camera shutter).

**Key mechanic, verified in the M3 1.3.1 bytecode:** both `IconButton` and clickable `Surface` apply `minimumInteractiveComponentSize()` *after* the caller's modifier. A caller-supplied `Modifier.size(40.dp)` is therefore the outermost layout modifier and clamps the whole node — ripple, hit area and all — to 40dp. Passing a size smaller than 48dp to an IconButton silently shrinks the touch target.

**Found and fixed (three violations, one near-miss):**

| Site | Was | Now |
|---|---|---|
| `LandEditScreen` overlap-banner dismiss `IconButton` | `Modifier.size(32.dp)` — a 32dp target, below every guideline | no size override; default 48dp target, 18dp glyph unchanged |
| `CornerPickerScreen` nudge pad + step cell (`NUDGE_CELL`) | 40dp cells on an IconButton/TextButton | `NUDGE_CELL = 48.dp` |
| `CornerPickerScreen` mark-source buttons row | `Modifier.size(40.dp)` per button, while the comment above it claimed "48 dp touch target via the IconButton default" — the size override defeated exactly the default the comment relied on | no size override; the comment now states the actual mechanism |
| `MapChrome` floating map controls (`MAP_CONTROL_SIZE`) | 44dp `Surface(onClick)` circle — target and visual in one box | 48dp; every control grows by the same four points, so the floating column keeps its even rhythm |

The corner-picker fixes change pixels on a captured surface (the picker's control card); the baselines were re-recorded in the same commit — see §8.

**Deliberately left:**

- `PatokCaptureScreen`'s shutter (72dp FilledIconButton) and the list cards' whole-row hit targets are already fine.
- `LandShapeThumb`'s 44dp Surface is not clickable — it is a semantics-labelled thumbnail, not a control.
- No `Row(...).clickable` smaller than 48dp was found anywhere.

## 3. Contrast

**Checked:** all hardcoded `Color(0x...)` literals in `ui/` (outside `theme/`); every theme-token pair against WCAG AA (4.5:1 body text, 3:1 large text and UI graphics), computing the 12% status-chip container blend exactly.

**Found, part A — hard-coded literals that bypassed the theme:** `TelemetryPanel.SignalDot` and `LandEditScreen.QualityChip` each carried a private GPS-quality ramp (`#EF6C00` / `#558B2F` / `#2E7D32`). Both components drew those frozen light-theme values in dark theme too: the two greens measure 3.26:1 and 3.98:1 as text on a dark surface — below AA — and the ramp duplicated colors the design system already owns. **Fixed:** both now read `LocalLandColors` (`error` / `warning` / `fair` / `success`), which switch with the theme.

**Found, part B — the light semantic tokens themselves fail AA where §4 of DESIGN_SYSTEM.md puts them:** a status chip's label is `labelMedium` (12sp — body size, 4.5:1 required) drawn in the full-saturation token color on a container of the same color at 12% alpha. On the Neutral98 paper the chips actually sit on:

| Token | Was | Ratio on paper (text on own 12% container) | Now | Ratio now |
|---|---|---|---|---|
| `Success` | `#2E7D32` | 4.28:1 (3.88:1 on a Neutral94 card) | `#1E5E30` | 6.30:1 (5.70:1) |
| `Warning` | `#B26A00` | 3.56:1 (3.25:1) | `#7A4C00` | 5.97:1 (5.40:1) |
| `Info` | `#0277BD` | 3.98:1 | `#01579B` | 5.96:1 (5.43:1) |

Hues are unchanged, so the colorblind-safety pairing in DESIGN_SYSTEM.md §4 (green/amber/brown/blue) is intact; the container fill shifts only because it is 12% of the same color. The dark-theme values (5.0–9.6:1) were already compliant and were left untouched.

**Found, part C — the ramp had no token for its middle step.** Collapsing four signal levels onto three tokens would have destroyed information a surveyor acts on, so a `fair`/`FairDark` pair was added (`#38631A` light — 5.79:1 on paper as chip text, `#C5E1A5` dark — 9.94:1) and registered in DESIGN_SYSTEM.md §2.1.

**Verified passing, no change needed:** every M3 role assignment in `Theme.kt` — `onSurface` 16.7:1, `onSurfaceVariant` 9.1:1, `primary` 5.97:1 light / 11.2:1 dark, `error` 6.3:1 / 10.9:1, the dark status tokens 5.0–9.6:1.

**Deliberately left:** the camera preview chrome (white reticle, white 92%-alpha shutter, black shutter glyph) — the feed underneath is not a theme surface, and the white-over-video convention is the one every camera app trains into users. Contrast there is a property of the camera image, not of the palette.

## 4. Headings and semantics

**Checked:** `heading()` usage, screen-title patterns, form-field label wiring, list-row announcement structure.

**Found:** form fields are all M3 text fields with a `label` — TalkBack reads them correctly as-is; the settings rows use `toggleable`/`clickable` with roles and a `selectableGroup`, which is the right shape; the list rows merge their descendants (clickable container) so a parcel is announced as one coherent read of name → area → distance → parcel number → coordinates. But only one `heading()` existed in the whole tree (the list's group headers), so TalkBack had no way to jump between screens' sections or between sections of the help text.

**Fixed (all semantics-only — no pixel changes):**

- `semantics { heading() }` on every screen title: Tools, Reports, Settings, Recently Deleted, Component Gallery, the editor, the parcels list, Owners list/form/detail, Help Center, and `MapTitle` (the title chip on the map-style chrome: offline maps, preview, shape, map, corner picker).
- `heading()` on the help document's `Heading` blocks (all three levels) — a help page is the one screen where jumping between headings matters most.
- `heading()` on each settings-card overline, so the settings groups are navigable.
- The swipe-to-delete gesture is not a gesture TalkBack can perform, so the list now also exposes Delete as a custom accessibility action on each row (`LandCard.deleteActionLabel`/`onDeleteAction`) — the same `viewModel.delete` path, the same undo window. The label reuses the existing `action_delete` string, so no new strings were needed.

**Deliberately left:** the selection top bar's count text is state, not a page heading; marking it would put a second heading on the same screen.

## 5. Dynamic font scale

**Checked:** every fixed `height(...)` in `ui/` for text it could clip at fontScale 2.0.

**Found:** the tree already uses `heightIn(min = ...)` for everything text-bearing (the editor's rows and sheets, the 48/56/72dp minimums). The only absolute heights are non-text: the 200dp map card in the detail screen (a map canvas), the parcel hero's 112dp polygon (a drawing, and itself scaled by the collapse fraction), the 6dp bullet dot in the help screen, the scale-bar ticks, and spacers. `maxLines = 1` with `overflow = Ellipsis` handles the long-string cases instead of clipping.

**Fixed:** nothing — no clipping risk found.

## 6. TalkBack order pitfalls

**Checked:** every `clearAndSetSemantics` and any semantics that could silence a large subtree.

**Found:**

- `MapChrome`'s drop-corner crosshair canvas — `clearAndSetSemantics { }` on a pure drawing. Correct: it is decoration over a map that already announces itself, and silencing it removes a focusable non-node from the order. **Left as is.**
- `TelemetryPanel` — two `clearAndSetSemantics { contentDescription = ... }` merges (the access chip and the collapsed readout) that turn fragmented readings ("plus or minus 4 m", "7 slash 12 sat") into single sentences. This is the pattern to imitate, not a pitfall. **Left as is.**
- `MapScaleBar` — `clearAndSetSemantics { }` contradicted its own comment ("One label reads better to a screen reader than a bar it cannot see"): the label was removed from the tree entirely. **Fixed:** the cleared semantics now carry `contentDescription = step.label` ("100 m"), so the scale is announced and the drawn bar stays silent. Semantics-only; no pixel change.
- No `clearAndSetSemantics` on any screen root; the map's description and the picker's spoken state are all set on leaf nodes. The swipe-to-delete gap is handled in §4.

## 7. Bilingual strings

No new user-facing strings were needed: the custom delete action reuses `action_delete`, the scale bar reuses its own localized label, and every other fix is comments, semantics or tokens. `values/` and `values-in/` therefore remain in sync.

## 8. Screenshot baselines — what changed and why

Twelve baselines were re-recorded on this branch, and every pixel difference was verified to come from one of the two visual fixes (the rest of this branch is semantics-only):

- **Contrast (§3)** — `parcel_hero_light_en` and `list_row_parts_light_en` (the light status-chip labels recoloured by the darkened tokens; the diff is confined to the chip text), and `gallery_light_en`, `gallery_light_in`, `gallery_dark_en`, `gallery_dark_in` (the gallery's swatch grid displays both themes' token values and their packed-ARGB hex labels, so both captures shift when a light value changes; the diff is confined to the swatch region).
- **Touch targets (§2)** — `corner_picker_light_en`, `corner_picker_light_in`, `corner_picker_dark_en`, `corner_picker_dark_in` (the picker's control-card rows grow to the 48dp minimum: nudge cells 40→48, source buttons 40→48; the top chrome and side controls grow through the `MapControl` fix), and `preview_light_en`, `preview_dark_en` (the preview screen composes `MapControl` for its back button and its quick-actions column, so the same 44→48 growth moves its chrome — no status colours involved).

Pixel-diffing each old baseline against its replacement shows the changed regions cluster exactly where the changed components sit (top chrome, the right-hand control column, the picker's bottom card, the chip/swatch areas) and nowhere else — the map's fallback message, the onboarding, settings, parcels-list and parcel-card surfaces are untouched.

`verifyRoborazziDebug` passes against the new baselines; `git diff --stat` on the screenshots directory confirms only the twelve files above changed.

## 9. Left for a follow-up

- **TalkBack traversal of the map itself** — the map view exposes a content description, but tile-level information is out of reach of any Compose-level fix and needs a device walk-through (§10).
- **`ComponentGalleryScreen` swatch labels** are rendered as 11sp text in `onSurfaceVariant` — compliant (9.1:1), but the gallery is the one screen where the raw token values are the content; a future token-registry screen might want them selectable/copyable.
- **The nudge pad's five 48dp cells** now span 248dp of the control card. That is comfortably inside a 411dp window, but if the picker ever grows a sixth control the compact-row design decision (its comment survives, updated) should be revisited as a whole rather than one dp at a time.

## 10. What to verify manually on a device

- TalkBack on the parcels list: each card should read as one coherent row, with a "Delete" custom action in the actions menu; the swipe gesture and the action should land in the same undo snackbar.
- TalkBack on the corner picker with a pending mark: each nudge button and source button should announce its label, and none of the buttons should feel cramped at the edges of the control card.
- TalkBack headings navigation (swipe down/up with the headings setting): titles on every screen, settings groups, help sections.
- The scale bar should be heard when focused ("100 m", localized).
- Dark theme on the editor: the GPS fix-quality chip words should now be light-on-dark and legible; same for the telemetry signal dot.
