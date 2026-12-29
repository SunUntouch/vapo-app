# Design system

The foundation of the UI: tokens, status colors, building blocks and wording. Everything lives in
`shared/src/commonMain/kotlin/sunny/app/sb/vapo/ui/` (tokens in `ui/theme/`). New and reworked screens
use these instead of own colors, sizes or button rows.

Debug builds have a preview page with every building block and a switch for the device state:
⚙ Settings → More → **Building blocks (debug)** (`ui/ComponentGallery.kt`).
Theme, corners and font size are changed on the design page and apply to the preview too.

## Tokens

`VapoTheme` (in `ui/Theme.kt`) wraps `MaterialExpressiveTheme` with the expressive motion scheme and
adds the tokens that Material does not have:

| Token | Access | Source |
|-------|--------|--------|
| Colors | `MaterialTheme.colorScheme` | `theme/SchemeBuilder.kt`, from three seed colors |
| Status colors | `VapoTheme.status` | `theme/StatusColors.kt` |
| Type scale | `MaterialTheme.typography`, `VapoTheme.typography` | `theme/VapoTypography.kt` |
| Corners | `VapoTheme.shapes` | `theme/VapoShapes.kt` |
| Spacing | `Spacing` | `theme/Spacing.kt` |

**Spacing** (dp): `xs` 4, `s` 8, `m` 12, `l` 16, `xl` 24. Prefer the names with a meaning:
`screenEdge`, `cardPadding`, `betweenCards`, `groupGap` (2 dp inside a group).
Older screens still contain plain `.dp` values; they move over when a screen is reworked.

**Corners** all follow the corner setting (0–32 dp, default 16). With 0 everything is square.
Connected groups have round outer and small inner corners (`connectedShape`).

**Type:** system font. The current temperature uses `dialNumber` (56 sp, tabular figures) and is capped
with `cappedSp`, so that a large font does not push it out of the dial. Button texts never hyphenate
inside a word.

**Surfaces:** cards use `surfaceContainer` (`vapoCardColors()`), so that tracks, chips and buttons on
them stay visible.

## Status colors

Four roles with the same meaning in every palette. Their hue is turned towards the palette's accent by
at most 15°, so they fit without changing their meaning.

| Role | Meaning |
|------|---------|
| `heat` | heater on (ring, glow, heater toggle), also once the target is reached |
| `ready` | the sentence "ready" and a live connection |
| `air` | pump running, balloon progress; together with the heater as a gradient from `heat` |
| `warn` | maintenance due, safety limits, favorite star |

Rules:

1. A status color **never marks a selection**. Selection is `secondaryContainer`, which is deliberately
   muted.
2. Color is **never the only signal**: add an icon, a shape change, a wave or words (a palette may
   itself be green or orange, and not everyone tells them apart).
3. No fifth color for "heater and pump": it is the gradient `heat` → `air`.

The ring of the dial and the temperature bar derive their look from `dialLook(heaterOn, pumpOn, ready)`:

| Device state | Color | Current temperature | Glow |
|--------------|-------|---------------------|------|
| off | neutral | smooth | none |
| heating | heat | wavy | steady |
| ready | heat | smooth | pulsing |
| pump only | air | wavy | none |
| heater and pump | gradient heat → air | wavy | steady, gradient heat → air |

The glow of "heater and pump" runs through the same gradient as the ring (a sweep along the arc on the
dial, left to right on the bar); it is only drawn anew when the temperature changes.

With "remove animations" in the system settings (`rememberReducedMotion()`) nothing waves or pulses,
and there is no steam.

## Control page

From top to bottom (portrait): header, connection, due maintenance, **status sentence**, dial, target
temperature, quick select, heat mode (Venty), heater and pump toggles, activity card, this session.

- The **status sentence** (`controlSentence` in `ControlSentence.kt`) says in one line what the device
  does: "Heating to 190 °C · about 45 s left", "Ready · 190 °C · off in 4:30", "Pump running · 12 s
  left · heating to 190 °C", "Cooling to 180 °C" (arrow down), "Heater off · now 168 °C". The remaining
  time comes from the rise of the last 30 s (`estimateHeatSeconds`); without an honest estimate the
  sentence leaves it out. The middle of the dial then holds only the number and the target.
- With a font of 150 % or more the bar replaces the dial. In landscape the sentence and the dial or bar
  stay on the left, everything else is on the right; the dial is used there when the left pane leaves it
  at least 180 dp (at most 260 dp, `paneDialSize` via `LocalPaneHeight`), otherwise the bar. A low
  portrait window (< 480 dp, e.g. split screen) takes the bar.
- **Steam** behind the page (optional, Design page, off by default): while the heater is on, denser and
  faster while pumping, none with "remove animations". Dark mode: the content color at low alpha.
  Light mode: a white body over a gray shadow at 20 % (plain gray wisps looked like smudges; at 5 %
  the shadow was invisible on the phone, and on a near-white page only the shadow gives contrast).
  The user's "steam strength" (50–200 %) scales the dark-mode wisp and the light-mode shadow.
  Every gradient fades to its own color at alpha 0, never to `Color.Transparent` (transparent black
  grays the edge).

## Outside the app (widgets, notification, tile)

- Switches keep the rule "fixed name, state below" (K2): the quick settings tile is named "Heater"
  and shows "on · 168 °C → 185 °C" / "off · 185 °C"; the icon-only widget buttons say name and
  state to screen readers.
- Temperatures are written as in the app (whole degrees, `degrees` / `degreesOrDash`).
- The device's badge symbol stands for the device: status bar icon (white), tile icon, HyperOS
  island picture and the tracker of the optional heating bar (in the accent or status color).
- Empty states say why and what to do (favorites widget: no stars, all hidden here, none for this
  device), with an icon like `EmptyState`.

## Building blocks

| Component | File | Use it for |
|-----------|------|------------|
| `StepperGroup`, `LabeledStepper` | `ButtonGroups.kt` | a number with −/+ (optionally big steps); the labeled form puts the label above, `compact` fits it into tight places |
| `ChoiceGroup` | `ButtonGroups.kt` | one choice out of a few **fixed** options; the chosen one is round and shows a check mark; a value outside the options marks none. `checkMark = false` for a switch between sub pages (history), which is navigation, not a setting |
| `ActionGroup`, `GroupAction` | `ButtonGroups.kt` | two or more **actions** that belong together (back up + restore, choose folder + back up now, copy + reset): one connected tonal group, every button equally wide and high, labels never break inside a word, symbol above the label with a large font |
| `WrappingChoiceGroup`, `choiceRows` | `ButtonGroups.kt` | a longer choice (quick temperatures): connected rows of at most 6 (3 with a large font), split evenly; `perRow` for longer labels (heat maps: 2) |
| `GroupLabel` | `ButtonGroups.kt` | the small label above a group ("Target temperature", "Quick select") |
| `groupShape` | `ButtonGroups.kt` | action pairs and other buttons that belong together |
| `StateToggle` | `StateToggle.kt` | switching a device function: fixed name, state below, "sending …" until the device confirms |
| `DialToggle` | `DialToggles.kt` | heater / pump as a 48 dp round symbol button beside the dial's gap (#56): outline = off, filled role + glow = on, optional draining countdown ring and caption; `DialWithToggles` places them relative to the dial |
| `StatusSentence` | `StatusSentence.kt` | saying what the device does, in the matching tone with its icon |
| `TempDial` | `TempDial.kt` | the round temperature control |
| `TempBar`, `rememberUseBarLayout`, `paneDialSize` | `TempBar.kt` | the same as a horizontal bar, for large fonts and when the dial has too little room |
| `StartSplitButton` | `StartSplitButton.kt` | "Start" with variants in a menu; `iconOnly` (▶ without the word) for narrow places such as the workflow tiles on the control page |
| `VapoCard`, `SectionLabel`, `ListGroup` | `Containers.kt` | cards, headings outside cards, rows that form one list; `entry(outlined = true)` frames the current row (2 dp `primary`) instead of filling it |
| `DevicesList`, `DeviceChip`, `DevicesSheet` | `DevicesList.kt` | the remembered devices as one list (current one framed with a check mark, others "Connect"), the device switch at the top of the control page and the sheet it opens (usage key `sheet.devices`) |
| `SignalBars` | `DevicesList.kt` | radio signal as three bars next to the words "Signal good / medium / weak" (`signalLevel`), never raw dBm |
| `FilterChipRow`, `ToggleChip`, `SortChipRow` | `ChipRows.kt` | filters and sorting over **dynamic** or multi-select lists; a chosen filter shows a check mark. `SortChipRow` = the filters plus ONE sort chip (sort icon, chosen key, direction arrow) that opens a menu of the keys; choosing the chosen key again flips the direction (one chip per key took three lines, #17). `ToggleChip` is one filter in front of the sort chip |
| `ChartLegend`, `TempChartLegend` | `ChartLegend.kt` | naming the series of a chart (see Charts) |
| `EmptyState`, `ErrorState` | `EmptyState.kt` | nothing to show, or something went wrong, with an optional action |
| `VapoTopBar` | `TopBar.kt` | title, back arrow (sub page) or close cross (editor) and actions of a page |
| `AppScaffold` | `AppScaffold.kt` | main navigation: bar in portrait, rail in landscape, none in full screen tasks |
| `EditorToolbar` | `EditorToolbar.kt` | floating undo / redo / filled "Save" button of an editor |
| `StepList` | `StepList.kt` | the steps of the workflow editor: one group of rows, the chosen one framed with its settings below |
| `ColumnReorderState` | `Reorder.kt` | drag to reorder inside a scrolling Column (the LazyColumn variant is `ReorderState`) |

`LiveState` (`Components.kt`) keeps the wanted and the reported value of a device setting apart: show
the wanted one at once, send changes conflated, and fall back to the report if the device never
confirms.

`StepperGroup`, `ChoiceGroup`, `WrappingChoiceGroup`, `StateToggle`, `StatusSentence`, `TempBar`, the
cards, the top bar, the scaffold and the dial are in use, and since the workflows tab was rebuilt
also `StartSplitButton`, `SortChipRow` (with the device filter in front) and `EmptyState`; the editor
uses `EditorToolbar`, `StepList` and the close cross of the top bar. The history tab added
`ListGroup`, `FilterChipRow` and `ChartLegend`; the device overview (v0.51) the framed `ListGroup` entry,
`DevicesList`, `DeviceChip` and `SignalBars`. `ErrorState` is ready but not yet placed on a screen
(only in the preview page).

## Navigation

Three tabs: **Device · Workflows · History**. The history tab has the sub pages Sessions, Statistics
and Protocol (`HistorySwitcher`); a session, a comparison and the raw Bluetooth data lie on top of
them and have a back arrow. `HistoryNav` holds where the user is, answers the back gesture and gives
the key for the usage statistics: a new page needs a key there (or in `VapoApp.screenKey`).

Page actions sit in the top bar (compare, search, settings), not at the end of a list: a "compare"
button below the session groups was not found at the phone test. A selection mode can also start by
holding a row (`ListGroup` entry with `onLongClick`); its actions stay fixed under the top bar.

## Charts

- Every chart names its series with a `ChartLegend` below it, or writes the values directly to the
  marks (bars with their duration). Colors alone never carry the meaning: a dashed line and a bar
  look different in the legend too.
- **Heating time** is drawn in the `heat` color (bars and heat maps of the statistics, the heater bar
  of a session chart); **pump phases** in the `air` color, as in the ring; counts such as workflow
  runs use the accent color.
- Dense labels (axes, map cells) follow the system font only up to 130 % (`CappedFontScale`); the
  figures around the chart follow it fully.
- The chart comes before its controls.

## Numbers and units

A number and its unit are joined with a narrow no-break space (`UNIT_SPACE`, U+202F), so "200 °C" or
"45 s" never break apart. Use `withUnit(value, unit)`, `Strings.temp` / `Strings.degrees` and the
duration formatters in `util/Format.kt`: `formatDurationReadable` ("2 h 05 min", "12 min 30 s") and
`formatDurationShort` for lists and chart bars (whole minutes, whole hours from ten hours on). Both
round to the nearest minute from one hour on, so one total reads the same on every page.
Durations are always written with `h`, `min` and `s`, never `h`/`m` glued to the number.

## Glossary

The same thing has the same word everywhere. `GlossaryTest` guards the most important ones.

| German | English | Not |
|--------|---------|-----|
| Ablauf | Workflow | "Workflow" in German texts |
| Sitzung | Session | "Session" in German texts |
| Ballon | Balloon | "Balloons" in German texts |
| Zug | Draw | "hit" |
| Pumpstoß | Pump burst | |
| Protokoll | Log | "BLE-Log" in German texts |
| Ziel | Target | "Soll" |
| Heizung / Pumpe | Heater / Pump | "Heizen" as the name of the switch (the verb stays) |

Names that users saved themselves (workflows, balloons) are never rewritten.
