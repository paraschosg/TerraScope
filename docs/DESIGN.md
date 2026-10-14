# TerraScope — Design Specification

Light theme only. JavaFX 25.0.4, no WebView. Theme: `src/main/resources/com/terrascope/ui/kit/theme.css`.
Colours CSS cannot reach (3D materials, the Swing terminal) are constants in `ui.kit.Palette`; a unit test
asserts both agree. Every ratio is computed (WCAG 2.x). dE00 = CIEDE2000 on Machado-2009 simulations.

## A. Principles

1. **Paper and ink.** White and warm-grey surfaces, graphite text, hairlines instead of boxes. Shadows only on things that float.
2. **One accent.** Terracotta marks the primary action or the current selection; at most one solid terracotta control per screen. Focus is slate.
3. **Shape, word, colour.** Every state and data category has a shape and a word. Colour is the third cue, never the only one.
4. **Data outranks decoration.** Tables are dense, square and unanimated. 3D never covers a table.
5. **The map holds still.** Nothing moves unless data or the user moved it. Every motion has a static equivalent.
6. **When in doubt, remove.** Show the one decision a screen needs; reveal options on request and remember them.

## B. Colour tokens

Screens use role and purpose tokens; ramp tokens (`-ts-n*`) are for `theme.css`. No raw hex outside `theme.css` and `Palette`.

### B1. Neutral ramp (warm grey)

| Token | Hex | Use | Contrast on n0 / n25 / n50 / n100 |
|---|---|---|---|
| `-ts-n0` | `#FFFFFF` | cards, inputs, tables, terminal | |
| `-ts-n25` | `#FBFAF8` | window, content, 3D backdrop | |
| `-ts-n50` | `#F6F4F0` | sidebar, status bar, table header | |
| `-ts-n100` | `#EEEBE5` | hover fill, segmented track | |
| `-ts-n200` | `#E2DED6` | hairlines, pressed fill, inactive selection | decorative |
| `-ts-n300` | `#CFC9BE` | strong hairline, 3D rings | decorative |
| `-ts-n400` | `#ABA59B` | disabled text and icons only | 2.44, exempt |
| `-ts-n500` | `#8C867C` | control borders, scroll thumb, marks. **Never text** | 3.61 / 3.46 / 3.28 / 3.03 |
| `-ts-n600` | `#6A655D` | secondary text, the lightest text colour | 5.78 / 5.54 / 5.26 / 4.85 |
| `-ts-n700` | `#524E47` | icons, unselected segment text | 8.26 / 7.92 / 7.52 / 6.95 |
| `-ts-n800` | `#38352F` | tooltip surface, terminal text | 12.22 |
| `-ts-n900` | `#211F1B` | primary text | 16.45 / 15.77 / 14.97 / 13.82 |

On n200, n600 reaches only 4.31: text on pressed or inactive-selected rows is `-ts-text` (12.26).

### B2. Roles and accent

| Token | Value | Use |
|---|---|---|
| `-ts-bg` / `-ts-surface` / `-ts-sunken` | n25 / n0 / n50 | window / cards, inputs, tables / sidebar, headers |
| `-ts-hover` / `-ts-pressed` | n100 / n200 | hover and pressed fills |
| `-ts-hover-veil` | `rgba(33,31,27,0.05)` | hover layer over tinted rows |
| `-ts-border` / `-ts-border-strong` / `-ts-border-control` | n200 / n300 / n500 | hairlines / control outlines |
| `-ts-text` / `-ts-text-secondary` / `-ts-text-disabled` | n900 / n600 / n400 | text |
| `-ts-text-on-accent` | n0 | text on accent, danger, tooltip fills |
| `-ts-icon` / `-ts-icon-muted` | n700 / n500 | icons |
| `-ts-accent` | `#A04A2C` | primary button, links, data selection. White on it 5.98; as text 5.98 / 5.73 / 5.44 / 5.02 |
| `-ts-accent-hover` / `-ts-accent-pressed` | `#843C23` / `#652E1B` | white on them 7.91 / 10.71 |
| `-ts-accent-mark` | `#B85C3A` | bars, progress, cursor, 3D highlight. Non-text: 4.53 / 4.34 / 4.12 / 3.81, on n200 3.38 |
| `-ts-accent-subtle` | `#FBF1EC` | navigation selection (n900 14.80, n600 5.20, accent 5.38) |
| `-ts-accent-muted` | `#F6E0D6` | hex highlight, terminal selection (n900 12.96) |
| `-ts-accent-border` | `#ECC3B1` | border of the NEW chip |
| `-ts-focus` | `#36566F` | focus ring: 7.72 / 7.40 / 7.03 / 6.49, on n200 5.76 |
| `-ts-focus-gap` | `-ts-bg` | gap between control and ring; containers redefine it (D4) |
| `-ts-select-bg` / `-ts-select-fg` | accent / n0 | focused data selection (5.98) |
| `-ts-select-bg-inactive` / `-ts-select-fg-inactive` | n200 / n900 | unfocused data selection (12.26) |
| `-ts-scrim` | `rgba(33,31,27,0.32)` | behind dialogs |
| `-ts-term-bg` | n0 | pane around the terminal |

### B3. Semantic (always icon + word). Tokens `-ts-<role>`, `-ts-<role>-bg`, `-ts-<role>-border`

| Role | fg | bg | border | fg on n0 / own bg | Icon; words |
|---|---|---|---|---|---|
| success | `#4E6A35` | `#EEF2E6` | `#B9C7A4` | 6.11 / 5.37 | check-circle; Done, Valid, Online |
| warning | `#7D5A0E` | `#FAF1DA` | `#E0C681` | 6.28 / 5.58 | alert-triangle; Check |
| danger | `#7A1F2E` | `#F8E6E6` | `#E0AEB3` | 10.17 / 8.46 | alert-circle; Failed, Invalid |
| info | `#36566F` | `#EAF0F3` | `#B4C3CD` | 7.72 / 6.71 | info; plain sentence |

`-ts-danger-hover` `#631826`, `-ts-danger-pressed` `#4D121D`; white on danger / hover / pressed 10.17 / 12.43 / 14.79.
Scan diff: `+` success, `-` danger, `~` warning, each on its bg. Accent against danger: dE00 11.8 or more in every
vision type. Success, warning and accent are **not** separable by colour under red-green deficiency (worst 3.6):
icon and word carry the meaning.

### B4. Port states (8 px mark + the word `PortState.label()` in `-ts-text`; no chip background)

| State | Token | Hex | Mark | on n0 / n25 / n100 |
|---|---|---|---|---|
| open | `-ts-port-open` | `#4E6A35` | disc | 6.11 / 5.85 / 5.13 |
| filtered, open\|filtered, closed\|filtered, unfiltered | `-ts-port-filtered` | `#A07A18` | half disc | 3.96 / 3.80 / 3.33 |
| closed, unknown | `-ts-port-closed` | `#6A655D` | ring | 5.78 / 5.54 / 4.85 |

Worst pair of marks: dE00 11.6 deuteranopia, 12.8 protanopia.

### B5. Categorical data colours = protocol families

One colour per category, each 3:1 or better on n0, n25 and n50. Assign in this order; `-ts-viz-8` is always "Other".

| # | Token | Name | Hex | L* | on n0 / n50 | `ProtocolFamily` |
|---|---|---|---|---|---|---|
| 1 | `-ts-viz-1` | terracotta | `#A85A38` | 47 | 5.01 / 4.56 | WEB |
| 2 | `-ts-viz-2` | steel | `#5C85A3` | 54 | 3.93 / 3.58 | UDP |
| 3 | `-ts-viz-3` | umber | `#35221D` | 15 | 15.02 / 13.67 | LINK |
| 4 | `-ts-viz-4` | slate | `#243C4C` | 24 | 11.50 / 10.47 | TCP |
| 5 | `-ts-viz-5` | verdigris | `#1F6B69` | 41 | 6.24 / 5.68 | CONTROL |
| 6 | `-ts-viz-6` | moss | `#414918` | 29 | 9.58 / 8.72 | SECURE |
| 7 | `-ts-viz-7` | ochre | `#AD851F` | 58 | 3.41 / 3.10 | NAMES |
| 8 | `-ts-viz-8` | stone | `#8C867C` | 56 | 3.61 / 3.28 | OTHER |

Worst pair of the eight: dE00 20.5 normal, 11.3 protanopia, 11.2 deuteranopia, 12.7 tritanopia. L* steps separate
the warm colours (15, 29, 47, 58) and the cool ones (24, 41, 54). Charts: at most 6 series plus Other; every series
labelled with its glyph (B6) and name; values in mono; horizontal bars, stacked single bars and lines only.

Glyph paths, 10 x 10, as `-fx-shape` on a `ts-glyph` region (8 px for state marks):

```
square        M0 0H10V10H0Z
hollow square M0 0H10V10H0Z M2 2V8H8V2Z
half square   M0 0H10V10H0Z M5 2V8H8V2Z
disc          M5 0A5 5 0 1 1 5 10A5 5 0 1 1 5 0Z
ring          M5 0A5 5 0 1 1 5 10A5 5 0 1 1 5 0Z M5 2A3 3 0 1 0 5 8A3 3 0 1 0 5 2Z
half disc     M5 0A5 5 0 1 1 5 10A5 5 0 1 1 5 0Z M5 1.5V8.5A3.5 3.5 0 0 0 5 1.5Z
diamond       M5 0L10 5L5 10L0 5Z
plus          M3.5 0H6.5V3.5H10V6.5H6.5V10H3.5V6.5H0V3.5H3.5Z
dash          M0 3.5H10V6.5H0Z
triangle      M5 0.5L10 9.5H0Z
```

### B6. Packet-list rows (family = `ProtocolKind.family()`)

Identity, most reliable first: the Protocol word (column cannot be hidden), glyph shape, glyph ink, tint. Tints
help typical colour vision only (worst pair dE00 0.7 under protanopia). The glyph sits in a 20 px leading gutter
that stays `-ts-surface` in every state but selection, so it keeps its "on n0" contrast.

| Row | Tint `-ts-proto-<row>-bg` | L* | Text | Text on tint | Glyph (redundant mark) | Ink | Ink on tint |
|---|---|---|---|---|---|---|---|
| tcp | `#FFFFFF` | 100.0 | `-ts-text` | 16.45 | square | viz-4 | 11.50 |
| secure | `#F3F7E1` | 96.4 | `-ts-text` | 15.04 | half square | viz-6 | 8.76 |
| other | `#F6F4F0` | 96.2 | `-ts-text` | 14.97 | dash | viz-8 | 3.28 |
| names | `#FAF2D9` | 95.5 | `-ts-text` | 14.70 | ring | viz-7 | 3.05 |
| control | `#DFF4F2` | 94.7 | `-ts-text` | 14.38 | plus | viz-5 | 5.45 |
| udp | `#E6F0F8` | 94.3 | `-ts-text` | 14.24 | disc | viz-2 | 3.40 |
| web | `#FBE9E0` | 93.5 | `-ts-text` | 13.97 | hollow square | viz-1 | 4.26 |
| link | `#EFE8DF` | 92.3 | `-ts-text` | 13.53 | diamond | viz-3 | 12.35 |
| problem | `#F0BDBD` | 81.1 | `-ts-proto-problem-fg` `#5C1622` | 7.98 | family glyph + triangle | family ink | gutter |

Hovered rows: text 12.33 or better (problem 7.30). A problem row (reset, retransmission, duplicate ACK, checksum,
malformed) adds three cues: a tint 11 L* darker than any other, an alert-triangle before the Info text, and the
reason in brackets in Consolas Bold (`[Retransmission] 443 > 51544`). Rows use `-ts-row-fg` only. Selected:
`-ts-select-bg`, white text and glyph (3.62:1 or more against every tint); unfocused: n200, n900 text and glyph.

### B7. Terminal (`Palette` constants for the JediTerm settings provider; no PowerShell bootstrap)

Background `#FFFFFF`, text `#38352F` (12.22), cursor block `#B85C3A` (4.53), selection `#F6E0D6` with `#211F1B`
(12.96), search hit `#E0C681` with `#211F1B` (9.84). All 16 text colours are dark (5.48 or better on white); cell
backgrounds use their own light table. Worst text-on-background pair of the two tables: 4.55.

```
text 0-7     #211F1B #9A2F2A #4E6A35 #7D5A0E #36566F #7B4B66 #1F6F6D #524E47
text 8-15    #6A655D #B23A2E #547233 #87620F #426C88 #8E5577 #217371 #211F1B
background   #EEEBE5 #F8E6E6 #EEF2E6 #FAF1DA #EAF0F3 #F3E9EF #E6F4F3 #FFFFFF   (8-15 repeat 0-7)
```

## C. `theme.css` token block

```css
.root {
  -ts-n0:#FFFFFF; -ts-n25:#FBFAF8; -ts-n50:#F6F4F0; -ts-n100:#EEEBE5; -ts-n200:#E2DED6; -ts-n300:#CFC9BE;
  -ts-n400:#ABA59B; -ts-n500:#8C867C; -ts-n600:#6A655D; -ts-n700:#524E47; -ts-n800:#38352F; -ts-n900:#211F1B;
  -ts-bg:-ts-n25; -ts-surface:-ts-n0; -ts-sunken:-ts-n50; -ts-hover:-ts-n100; -ts-pressed:-ts-n200;
  -ts-hover-veil:rgba(33,31,27,0.05); -ts-scrim:rgba(33,31,27,0.32);
  -ts-border:-ts-n200; -ts-border-strong:-ts-n300; -ts-border-control:-ts-n500;
  -ts-text:-ts-n900; -ts-text-secondary:-ts-n600; -ts-text-disabled:-ts-n400; -ts-text-on-accent:-ts-n0;
  -ts-icon:-ts-n700; -ts-icon-muted:-ts-n500;
  -ts-accent:#A04A2C; -ts-accent-hover:#843C23; -ts-accent-pressed:#652E1B; -ts-accent-mark:#B85C3A;
  -ts-accent-subtle:#FBF1EC; -ts-accent-muted:#F6E0D6; -ts-accent-border:#ECC3B1;
  -ts-focus:#36566F; -ts-focus-gap:-ts-bg;
  -ts-select-bg:-ts-accent; -ts-select-fg:-ts-n0;
  -ts-select-bg-inactive:-ts-n200; -ts-select-fg-inactive:-ts-n900;
  -ts-success:#4E6A35; -ts-success-bg:#EEF2E6; -ts-success-border:#B9C7A4;
  -ts-warning:#7D5A0E; -ts-warning-bg:#FAF1DA; -ts-warning-border:#E0C681;
  -ts-danger:#7A1F2E; -ts-danger-bg:#F8E6E6; -ts-danger-border:#E0AEB3;
  -ts-danger-hover:#631826; -ts-danger-pressed:#4D121D;
  -ts-info:#36566F; -ts-info-bg:#EAF0F3; -ts-info-border:#B4C3CD;
  -ts-port-open:#4E6A35; -ts-port-filtered:#A07A18; -ts-port-closed:#6A655D;
  -ts-viz-1:#A85A38; -ts-viz-2:#5C85A3; -ts-viz-3:#35221D; -ts-viz-4:#243C4C;
  -ts-viz-5:#1F6B69; -ts-viz-6:#414918; -ts-viz-7:#AD851F; -ts-viz-8:#8C867C;
  -ts-proto-tcp-bg:#FFFFFF; -ts-proto-secure-bg:#F3F7E1; -ts-proto-other-bg:#F6F4F0;
  -ts-proto-names-bg:#FAF2D9; -ts-proto-control-bg:#DFF4F2; -ts-proto-udp-bg:#E6F0F8;
  -ts-proto-web-bg:#FBE9E0; -ts-proto-link-bg:#EFE8DF;
  -ts-proto-problem-bg:#F0BDBD; -ts-proto-problem-fg:#5C1622;
  /* row-local, redefined per row */
  -ts-row-bg:-ts-surface; -ts-row-fg:-ts-text; -ts-row-ink:-ts-viz-8; -ts-row-veil:transparent;
  -ts-term-bg:-ts-n0;
  -ts-gateway:#5B4636;          /* map gateway and group hubs, = the 3D gateway (G) */
  /* Modena remap */
  -fx-base:-ts-n50; -fx-background:-ts-n25;
  -fx-control-inner-background:-ts-n0; -fx-control-inner-background-alt:-ts-n0;
  -fx-accent:-ts-accent; -fx-default-button:-ts-accent;
  -fx-focus-color:-ts-focus; -fx-faint-focus-color:transparent;
  -fx-selection-bar:-ts-accent; -fx-selection-bar-non-focused:-ts-n200;
  -fx-dark-text-color:-ts-n900; -fx-mid-text-color:-ts-n900; -fx-light-text-color:-ts-n0;
  -fx-box-border:-ts-n200;
  -fx-font-family:"Segoe UI"; -fx-font-size:13px;
}
.text { -fx-font-smoothing-type:lcd; }
.ikonli-font-icon { -fx-icon-color:-ts-icon; -fx-icon-size:16; }
```

## D. Type, spacing, radii, elevation, focus

### D1. Type

Installed and addressable on the target machine: `Segoe UI`, `Segoe UI Semibold`, `Segoe UI Semilight`, `Consolas`.
Weight is chosen by **family name**; `-fx-font-weight: bold` only for Consolas. Segoe UI Variable Text/Display and
Cascadia are not available. `ui.kit` verifies `Font.font(name, 13).getFamily()` at startup.

| Class | Family | px | Colour | Use |
|---|---|---|---|---|
| `ts-display` | Segoe UI Semilight | 30 | text | sign-in heading |
| `ts-stat` | Segoe UI Semilight | 28 | text | stat numbers |
| `ts-title` | Segoe UI Semibold | 20 | text | screen title, dialog title |
| `ts-section` | Segoe UI Semibold | 14 | text | card and panel headings |
| `ts-body` | Segoe UI | 13 | text | default; wrapped text `-fx-line-spacing: 3` |
| `ts-body-strong` | Segoe UI Semibold | 13 | text | emphasis, selected item, primary button |
| `ts-caption` | Segoe UI | 12 | text-secondary | help, metadata, status bar |
| `ts-label` | Segoe UI Semibold | 11 | text-secondary | field labels, table headers, stat labels; UPPERCASE, done in Java |
| `ts-mono` | Consolas | 12 | text | tables, addresses, ports, hex, numbers that change or align |
| `ts-mono-lg` | Consolas | 13 | text | target, ports and filter inputs; terminal |

Nothing below 11 px. No italic. Underline only for links. Mono column width = characters x measured glyph width + 16.

### D2. Spacing and sizes (px). Scale: 2, 4, 8, 12, 16, 24, 32, 48

| Item | Value |
|---|---|
| icon to label; between buttons | 8 |
| label to its field or value | 4 |
| between form fields; between cards; card padding | 16 |
| content padding: overview and form screens / data screens | 24 / 0 (panes meet at hairlines) |
| control height compact / default / large | 28 / 32 / 40 |
| minimum pointer target | 28 x 28 (24 x 24 inside rows) |
| row heights | packet 22, hex 20, tree 22, port table 26, standard 32, two-line 44, nav 36, header 28 |
| icon sizes | 16 inline, 20 navigation and toolbars, 32 empty states |

### D3. Radii and elevation

Radii: 0 tables, trees, hex, split panes, terminal · 2 table chips, chart bars · 4 buttons, inputs, segments,
tooltips, nav items · 8 cards, popups, dialogs, toasts, banners · 999 status chips, switch.

| Level | `-fx-effect` | Use |
|---|---|---|
| e0 | none; 1 px `-ts-border` | cards, panels |
| e1 | `dropshadow(gaussian, rgba(33,31,27,0.08), 8, 0, 0, 2)` | hovered clickable card, selected segment |
| e2 | `dropshadow(gaussian, rgba(33,31,27,0.12), 16, 0, 0, 4)` | menus, combo popups, tooltips |
| e3 | `dropshadow(gaussian, rgba(33,31,27,0.18), 32, 0, 0, 12)` | dialogs, toasts |

Never an effect on rows, cells or anything inside a virtualised control.

### D4. Focus ring

2 px `-ts-focus`, 2 px gap in `-ts-focus-gap`, shown instantly on `:focus-visible` (text inputs: `:focused`).
Tables and trees: inner ring on the container. Parents that clip give 4 px padding.

```css
.button:focus-visible {            /* buttons, toggles, chips, nav items, cards */
  -fx-background-color: -ts-focus, -ts-focus-gap, -ts-border-control, -ts-surface;
  -fx-background-insets: -4, -2, 0, 1;  -fx-background-radius: 8, 6, 4, 3; }
.text-field:focused {              /* inputs, combo boxes, anything in a clipping parent */
  -fx-background-color: -ts-focus, -ts-surface;  -fx-background-insets: 0, 2; }
.ts-card, .ts-dialog, .table-view, .tree-view { -ts-focus-gap: -ts-surface; }
.ts-sidebar, .ts-statusbar { -ts-focus-gap: -ts-sunken; }
```

## E. Components

`theme.css` is added to the scene on top of Modena. Borders are layered `-fx-background-color` +
`-fx-background-insets`; every state sets them. Disabled controls set `-fx-opacity: 1` and use explicit colours.

| Control | Style class | Key values |
|---|---|---|
| Button, secondary | `.button`, `ts-btn-secondary` | h 32 (`ts-compact` 28, `ts-large` 40), padding 0 14, radius 4. Fill surface, 1 px border-control, text `-ts-text`. Hover fill sunken; pressed fill hover. Disabled: border n300, text disabled |
| Button, primary | `ts-btn-primary` | fill accent, text on-accent Semibold; hover accent-hover; pressed accent-pressed; disabled fill n200, text n400. While work runs it becomes a secondary "Stop" with a square icon |
| Button, ghost | `ts-btn-ghost` | transparent; hover fill hover; pressed fill pressed. Icon-only: 32 x 32 with tooltip and `accessibleText` |
| Button, danger | `ts-btn-danger`; `ts-btn-danger-solid` | outline: fill surface, 1 px danger, text danger, leading icon; hover fill danger-bg (8.46); pressed fill danger-border (5.27). Solid (fill danger, white text): only the confirm button of a destructive dialog, never beside a primary |
| Text field | `.text-field`, `.password-field`, `.text-area`; `ts-mono` for target, ports, filters | h 32, padding 0 10, radius 4, fill surface, 1 px border-control; hover border n600; prompt text-secondary (5.78). Label above (`ts-label`), help below (`ts-caption`). `:invalid`: 2 px danger border, alert-circle, message saying how to fix it. `:valid` (filters): success check, "Valid filter" |
| Combo box | `.combo-box`, `.choice-box` | box as text field; arrow = filled 10 x 6 chevron in `-ts-icon`. Popup: surface, radius 8, padding 4, e2; cell h 32; hover fill hover; selected fill accent-subtle, Semibold, trailing check |
| Segmented control | `ts-segmented` (`HBox` of `ToggleButton`s, one `ToggleGroup`) | track n100, radius 4, padding 2; segment h 28, padding 0 12, text n700 (6.95); selected: fill surface, 1 px border-control, Semibold, e1. Exactly one always selected |
| Switch, check box, radio | `ts-switch`, `.check-box`, `.radio-button` | switch 36 x 20 pill, off n500, on accent, white thumb, the word "On" or "Off" beside it. Boxes 16 px, 1 px border-control; selected fill accent, white mark |
| Tabs | `.tab-pane`; `ts-tabs-closable` | underline style; tab h 36, padding 0 12, label text-secondary; selected Semibold `-ts-text` + 2 px accent-mark bar. Counts as text ("Ports 5"). Close: 16 px x in a 24 px target |
| Table view | `.table-view`; `ts-table-dense` (26 px); `ts-packet-table` (22 px) | fill surface, no border, radius 0, fixed cell size. Header h 28, fill sunken, `ts-label`, numbers right-aligned. Rows 32, 1 px n100 rule, no zebra; cell padding 0 8; ellipsis + tooltip; hover-veil. Rows of 26 or less: data selection. Taller rows: navigation selection (fill accent-subtle, 3 px accent-mark leading bar, Semibold). Placeholder `ts-empty` |
| Tree view | `.tree-view`; `ts-detail-tree` | cell h 22, indent 16, 8 px filled chevron n600. Layer rows h 26, fill sunken, Semibold, family glyph. Field name Segoe UI 12 n700, value `ts-mono`. Data selection |
| Hex dump | `ts-hex` | row 20, `ts-mono`; offset and non-printable `.` in text-secondary; selected field bytes fill accent-muted + 1 px accent underline |
| Split pane, scroll bar | `.split-pane`, `.scroll-bar` | divider: hit area 7, line 1 px border, 3 px accent-mark on hover or drag. Scroll bar: 12 px, no track, no arrows, thumb n500 radius 3 (hover n600) |
| Tooltip | `.tooltip` | fill n800, text n0 12 px (12.22), radius 4, padding 6 8, e2, max width 320, delay 500 ms |
| Progress | `.progress-bar`; `ts-spinner` | 2 px tall, track n200, bar accent-mark, always beside a text reading ("142 of 254 addresses"). Indeterminate: 25 % bar, 1400 ms. Spinner: 16 px ring n300, accent-mark arc, 900 ms |
| Card | `ts-card` | fill surface, 1 px border, radius 8, padding 16, no shadow; heading `ts-section`. Clickable: hover border-strong + e1 |
| Stat tile | `ts-stat-strip` > `ts-stat-tile` | one card, four tiles separated by 1 px rules: `ts-label`, `ts-stat`, `ts-caption` delta in words. No green or red |
| Chip, badge | `ts-chip` + `-success` `-warning` `-danger` `-info` `-neutral` `-new`; `ts-chip-table` | h 20, pill, padding 0 8, semantic bg + 1 px border, `ts-label` text in semantic fg, leading 8 px mark. Neutral: n100, text n700. New: accent-subtle, accent-border, text accent (5.38), diamond. Table chip: h 18, radius 2, no border |
| Legend | `ts-legend` | collapsible card, 220 wide, rows 24: glyph or mark, name, optional mono value. On every view that encodes data by colour |
| Empty state | `ts-empty` | centred, max width 360: 32 px icon (icon-muted), `ts-section` headline, `ts-body` text-secondary, one button. No 3D |
| Toast | `ts-toast` + `-info` `-success` `-warning` `-danger` | bottom right above the status bar, width 360, surface, 1 px border, radius 8, e3; 3 px bar and 20 px icon in semantic fg; title `ts-body-strong`, message text-secondary. Info and success leave after 6 s; warning and danger stay. At most 3; all also go to Recent activity |
| Dialog, banner | `ts-dialog` over `ts-scrim`; `ts-banner` | in-scene modal in the shell root `StackPane`; width 480, surface, radius 8, e3, padding 24, title `ts-title`; buttons right-aligned, affirmative rightmost; Enter = default, Esc = cancel; focus trapped and restored. Banner: inline strip, radius 8, semantic bg, border, icon |
| Navigation item | `ts-nav-item` | h 36, radius 4, icon 20 + label; hover fill hover; selected: fill surface, Semibold, 3 x 20 accent-mark leading bar |

State marks (8 px): disc = on, open, online; half disc = partial, filtered; ring = off, closed, offline;
triangle = problem; diamond = new; square = stopped; `+` `-` `~` = added, removed, changed.

Packet rows (the row factory sets one `:proto-<family>` pseudo-class, plus `:problem`):

```css
.ts-packet-table .table-row-cell {
  -fx-background-color: -ts-surface, -ts-row-bg, -ts-row-veil;
  -fx-background-insets: 0, 0 0 0 20, 0 0 0 20;  -fx-cell-size: 22;  -fx-padding: 0; }
.ts-packet-table .table-cell { -fx-text-fill: -ts-row-fg; -fx-font-family: "Consolas"; -fx-font-size: 12px; }
.ts-packet-table .ts-glyph { -fx-background-color: -ts-row-ink; }
.ts-packet-table .table-row-cell:proto-web { -ts-row-bg: -ts-proto-web-bg; -ts-row-ink: -ts-viz-1; }
/* same for udp (viz-2), link (3), tcp (4), control (5), secure (6), names (7), other (8) */
.ts-packet-table .table-row-cell:problem { -ts-row-bg: -ts-proto-problem-bg; -ts-row-fg: -ts-proto-problem-fg; }
.ts-packet-table .table-row-cell:hover { -ts-row-veil: -ts-hover-veil; }
.ts-packet-table .table-row-cell:selected { -ts-row-bg: -ts-select-bg-inactive; -ts-row-fg: -ts-select-fg-inactive;
  -ts-row-ink: -ts-text; -ts-row-veil: transparent; -fx-background-insets: 0; }
.ts-packet-table:focused .table-row-cell:selected {
  -ts-row-bg: -ts-select-bg; -ts-row-fg: -ts-select-fg; -ts-row-ink: -ts-select-fg; }
```

Packet columns: glyph 20; No. 7 ch right; Time 12 ch right; Source, Destination 15 ch (39 for IPv6); Protocol
8 ch; Length 6 ch right; Info fills.

## F. App shell and screens

Window default 1440 x 900, minimum 1100 x 700, native title bar.

| Region | Size, surface | Content |
|---|---|---|
| Sidebar `ts-sidebar` | 232, collapsed 56 (automatic below 1280 wide); sunken | brand row 56, seven nav items; Account & Settings, Collapse at the bottom |
| Top bar `ts-topbar` | h 48; bg | screen title `ts-title`; account button (menu: Account & Settings, Sign out) |
| Status bar `ts-statusbar` | h 28; sunken | `ts-caption`. Left: activity as mark + words, engine, capture driver. Right: "Recording: scans, devices, summaries" |

Shortcuts: `Ctrl+1..9` and `Ctrl+0` for the first ten screens in navigation order (Account & Settings, last, is in the account menu), `Ctrl+B` sidebar, `Ctrl+Enter` start scan, `Ctrl+E` start or stop capture,
`Ctrl+/` display filter, `Esc` close.

```
+----------------+-----------------------------------------+
| (+) TerraScope | Scanner                     (AL) Alex v | 48
| | # Dashboard  +-----------------------------------------+
|   @ Scanner    |                                         |
|   ~ Capture    |            CONTENT  -ts-bg              |
|   * Topology   |                                         |
|   ) Nearby     |                                         |
|   > Terminal   |                                         |
|   = History    |                                         |
|   o Account    |                                         |
+----------------+-----------------------------------------+
| ( ) Idle | Engine: Built-in     Recording: scans, devices| 28
```

**F1. Sign in / Create account** — no shell; the hero fills the window.

```
+----------------------------------------------------------+
|      . - ~ ~ - .     o       +------------------------+  |
|   , ' /  |  \  ' ,           | (+) TerraScope         |  |
| o-,--/---|---\---,--         | Sign in                |  |
|  ,  |  o-+-o  |   ,    o     | USERNAME [ alex      ] |  |
|   ,  \   |   /   ,           | PASSWORD [ ******* o ] |  |
|     ' - ~ ~ - '              | [       Sign in      ] |  |
|                              | New here? Create account| |
```

`ts-card` 360 wide, padding 32, 96 from the right edge, vertically centred; labels above fields; controls h 40;
lock note "Your account stays on this computer." Create account swaps the form in place: USERNAME, DISPLAY NAME
(optional), PASSWORD, CONFIRM PASSWORD, four strength segments (n200, filled n700) with a word ("Too short", "Weak",
"Fair", "Strong"). Errors sit under their field. Lockout relabels the disabled button "Try again in 4 min 12 s".

**F2. Dashboard** — padding 24.

```
|                           [ 7 days |*30 days*| All time ] |
| | SCANS RUN    | DEVICES FOUND | OPEN PORTS | PACKETS   | |
| | 42           | 31            | 118        | 1.84 M    | |
| | +6 this week | 3 new         | 4 newly open| 12 captures|
| +------------------------------------------------------+ |
| | Top protocols  [Packets|Bytes] | | Network map        | |
| | [] Secure |##########|   46 %  | |  (still 3D card)   | |
| | #  TCP    |#####|        21 %  | | 31 devices, 3 new  | |
| | Top talkers  | | Newly seen devices | | Recent activity| |
```

Bars: 12 thick, radius 2, family ink. First run: the strip shows 0 and one "Start here" card replaces the rest.

Network weather (header, left of the period selector): a 36 circle with sun / cloud / cloud-lightning on
`-ts-success-bg` / `-ts-warning-bg` / `-ts-danger-bg`, the word (Calm, Unsettled, Stormy) in `ts-heading`, a one-line
headline and at most three reasons in `ts-caption`. Stormy: a high IDS alert in the last 24 h or a high finding this
week. Unsettled: medium alerts or findings, or a device first seen in the last 24 h. Otherwise calm.

Activity heatmap (third row, full width): 84 days x 24 hours, cells square, gap 2, radius 2. One accent hue,
six steps from `-ts-n100` (nothing) to accent pressed, on a square-root scale so a single event is visible.
Hours on the left every 6, month names along the bottom. Filter [All|Scans|Captures|New devices|Wi-Fi, web, terminal]. Hover: date,
hour and a count per kind.

**F3. Scanner** — padding 0; left column 336 (300-440).

```
| TARGET [ 192.168.1.0/24 ]  PORTS [ top 1000 ]            |
| PROFILE [Ping sweep|Quick|*Standard*|Deep|Custom]        |
| ENGINE [*Built-in*|Nmap]                  [ Start scan ] |
| Standard checks the 1 000 most common ports. About 2 min.|
+--------------------+-------------------------------------+
| radar sweep (3D)   | 192.168.1.42  desk-pc.lan           |
| 336 x 220          | Ports 5 | Services | TLS | Changes 2|
| =======--------    | PORT    STATE        SERVICE        |
| 142 of 254 [ Stop ]| 22/tcp  (*) open     ssh            |
| | 192.168.1.42  5  | 135/tcp (/) filtered msrpc          |
|   ...1.77 <> NEW 1 | [Compare with previous v] [Export v]|
```

The sentence under the profile states the settings and an honest duration. Device list: two-line rows, navigation
selection. Compare adds `+` `-` `~` before addresses and fills the Changes tab.

**F4. Capture** — padding 0. Before a capture: connection list, optional filter, Start capture (padding 24).

```
| [Wi-Fi v] [ tcp port 443 ] [ Start capture ] [Open] [Save]|
| (*) Capturing on Wi-Fi  12 482 packets  [x] Follow latest|
| [ ip.addr == 192.168.1.42 && tls (ok) ] [Apply] 312 shown|
+---------------------------------------+------------------+
|    NO.  TIME     SOURCE       PROTO   | Live | Protocols |
| [] 1201 1.204118 192.168.1.42 TLS     | traffic (3D)     |
| #  1202 1.204391 142.250.7.3  TCP     | 328 x 240        |
| #  1204 1.231554 /!\ [Retransmission] | TOP TALKERS      |
+-------------------+-------------------+ 192.168.1.42     |
| v Internet Protocol| 0010 02 39 8a 1c | LEGEND [] # O o  |
```

Packet list 55 % over detail tree and hex 45 %; drawer 360, toggled. "Follow latest" switches itself off when the
user scrolls or selects. Nothing selected: "Select a packet to see its layers and bytes."

[Packets|Flows] in the toolbar swaps the main area for a Sankey diagram: devices | services | destinations, bands
as wide as the bytes. Services take the categorical colours in order (Other is `-ts-viz-8`), bands the service's
colour at 38 % (62 % when hovered, 8 % for the rest); devices and destinations are `-ts-n700` boxes, 10 wide, gap 8,
at least 14 high. Eight nodes a column, the rest folded into Other. Destinations are named from the capture's own
DNS answers (grouped by registered domain) and the device list. Broadcasts and link-layer frames are left out.
Follows the display filter; refreshes every 3 s while live.

**F5. Topology** — padding 0; list 280 (toggled), map at least 480, detail 340 (on selection).

```
| [= Devices] [Filter] Labels [*Key*|All] [-][+] [Reset view]
+-------------+---------------------------+----------------+
| DEVICES 31  |      . - ~ ~ ~ - .        | 192.168.1.42   |
| | ...1.42   |   , '  o     o   ' ,      | desk-pc.lan    |
|   desk-pc   |  ,  o    \   /    o ,     | (*) Online     |
|   ...1.1    |  , [you]--(G)--o    ,     | OPEN PORTS 5   |
|   gateway   |   ' ,  o     o (o)new     | [Scan this device]
|   ...77 <>  | LEGEND (G) gateway [] you | [Open in Terminal]
```

List and detail sit beside the map, never over it. At 1100 wide only one of them is open.

**F6. Terminal** — padding 0; terminal on `-ts-term-bg`, inner padding 12; panel 300 (`Ctrl+Shift+P`).

```
| PowerShell 1 x | 192.168.1.42 x | +    (lock) Not recorded|
+--------------------------------------+-------------------+
| (i) Opened from 192.168.1.42.      x | QUICK COMMANDS    |
| PS C:\Users\alex> Test-NetConnection | DISCOVER          |
| TcpTestSucceeded : True              |  Show network settings
| PS C:\Users\alex> _                  |  Get-NetIPConfiguration
```

The terminal is a Swing widget in a `SwingNode`: colours B7, Consolas 13. Tab-bar notice: "Commands are not
recorded" (lock) or "Commands are recorded to your account" (eye). Quick commands insert text and never execute:
"Nothing runs until you press Enter." Closing a tab and `Application.stop()` call `dispose()`.

**F7. History & Devices** — padding 24 above the table; standard 32 px rows; drawer 340 on selection.

```
| [Scans|Captures|*Devices*] [ Search name, address, MAC ] |
| 31 devices, 3 new, 4 offline                  [Export v] |
+----------------------------------------+-----------------+
| DEVICE   TYPE     ADDRESS   SEEN STATUS| desk-pc.lan   x |
| | desk-pc 192.168.1.42 now   (*) Online| FIRST SEEN      |
|   -       192.168.1.77 09:14 <> New    | TIMELINE        |
|   printer 192.168.1.30 22 Sep ( ) Offline| [Rename] [Show on map]
```

Search matches are set in Semibold, not coloured. The Type column is a guess (`DeviceClassifier`) from
vendor, name, open ports and OS guess — camera, printer, phone, smart speaker, NAS, router, …; a dash
when unclear. Also in the CSV export.

**F8. Account & Settings** — padding 0; categories 232 (navigation selection); form column max 640, padding 32.

```
|   Profile       | Privacy & recording                    |
|   Password      | Your account remembers what the tools..|
| | Privacy & rec.| Scans                        (===O) On |
|   Your data     | Targets, devices found, open ports ... |
|   Engines       | Terminal commands            (O===) Off|
|   Capture       | Off by default because commands can ...|
|   Appearance    | (lock) Packet contents are never       |
|   About         | recorded.                              |
```

Settings apply at once; an inline "Saved" shows for 2 s. Your data: counts, "Export my data", then `ts-btn-danger`
"Delete my data…", "Delete my account…". Engines: Nmap path, shell path, terminal font size. Capture: stop at
N packets (default 1 000 000). Appearance: Reduce motion `[ Off | On ]`.

**F9. Nearby networks** — padding 0; drawer 340 on selection; bottom row 300-384 high (half the screen).

```
| [Rescan] Auto-refresh every 10 s (O==) Off | (*) Wi-Fi · Connected to Home   10 networks · 11:41:00 (eye) Recorded |
| (i) TerraScope only listens. It does not connect to or probe these networks.             |
+------------------------------------------------------------------------+-----------------+
| NETWORK          SECURITY     SIGNAL         BAND        CH     APS  VENDOR  LAST SEEN | Kafeneio Guest x|
| > Home (*)Conn.  (*) WPA2/3   ==== -48 dBm   2.4 + 5 GHz 6, 36  2    Ubiq.   now       | (*) Heard now   |
|   |- 02:..:01    (*) WPA2/3   ==== -48 dBm   5 GHz       36·80  W6   Ubiq.             | ( ) Open        |
|   Cafe Guest     ( ) Open     ==   -75 dBm   2.4 GHz     11     1    DrayTek now       | /!\ No password |
|   Old-Router     /!\ WEP      =    -80 dBm   2.4 GHz     1      1    Netgear 3 min ago | SIGNAL, BAND    |
+-----------------------------------------+------------------+                           | ACCESS POINTS   |
| Channels          [*2.4 GHz*|5|6]      | Signal map (3D)   |                           | Heard by        |
| ch 1  ====------   2 networks · least  |    o   o          |                           | listening only. |
| ch 6 [=========]   4 networks · yours  |  o [You] o       |                           |                 |
| Your network is on channel 6, shared   |     o-yours      |                           |                 |
| with 3 other networks. Channel 1 ...    | key: bands, shapes|                           |                 |
```

The connected network's drawer carries an experimental **Signal activity** pane (`SignalActivityPane`,
logic in `SignalActivity`): *Watch signal* samples the link's dBm every second and shows Quiet / Movement
near the Wi-Fi from the mean absolute change over a 30 s window, with a sparkline (success when quiet,
accent when moving) and a plain disclaimer. Coarse motion only; never identity, never a body.

The table is dense (26 px), sortable on every column, default strongest first; networks with several radios
unfold with the chevron, Right/Left or a double-click. A network not heard any more stays for ten minutes in
secondary text with its "Last seen". Below 820 px of table, Vendor and Last seen step aside. Security is a chip:
disc WPA2/WPA2-WPA3/WPA3/Enterprise (success), half disc WPA (warning), ring Open (warning), triangle WEP (danger).
The channel chart is horizontal bars per channel in the band's ink (2.4 GHz viz-1, 5 GHz viz-2, 6 GHz viz-5);
"your network" and "least crowded" are words, the own channel also has an accent-mark outline. The sentence under
it recommends only 1, 6 or 11 on 2.4 GHz and prefers channels without radar detection on 5 GHz; it never suggests
moving when nobody shares your channel. Auto-refresh is off by default and stops while the screen is hidden.

| State | Headline | Body | Button |
|---|---|---|---|
| Wi-Fi off | Wi-Fi is off | Wi-Fi is turned off. Turn Wi-Fi on (and flight mode off) in the quick settings, then rescan. | Check again |
| No adapter | No Wi-Fi adapter | This computer has no Wi-Fi adapter. Nearby networks needs a Wi-Fi adapter. … | Check again |
| Location blocked | Windows withholds the list of nearby networks. | Windows hides nearby networks from apps without location access. Open Settings › Privacy & security › Location, turn on Location services and "Let desktop apps access your location", then rescan. | Check again |
| Nothing heard | No networks heard | Your Wi-Fi adapter is listening but heard no networks. If Windows hides nearby networks, allow location access in Settings › Privacy & security › Location, then rescan. | Rescan |

**F10. Web check** — padding 0; a scope/target bar on top; the Sites tree 360 wide on the left; on the
right the selected page's Request/Response/Alerts and the Alerts-by-risk list. A passive review: no
attack payloads.

```
| Target [ http://localhost:3000            ] [Proxy only|*Spider*] [Start spider]   Export HTML  Export JSON |
| /!\ Authorised use — Scope: http://localhost:3000. Only review sites you own or are authorised to test.     |
| (i) Proxy listening on 127.0.0.1:8080. Point your browser here. Trust the local CA (…\web-ca\ca-cert.pem).  |
+---------------------------+--------------------------------------------------------------------------------+
| Sites                     | Selected page   [ Request | *Response* | Alerts ]                              |
| v demo-shop.test (/!\High)| HTTP 200 OK                                                                    |
|     account   (o Medium)  | Content-Type: text/html; charset=utf-8                                         |
|   v api       (o Medium)  | <html>…</html>                                                                 |
|       orders  (o Medium)  +--------------------------------------------------------------------------------+
|     login     (/!\High)   | Alerts by risk     1 high, 10 medium, 15 low, 6 info                           |
|     products  (o Medium)  | [/!\ High]  Login form submits over http        demo-shop.test/login · CWE-319 |
| v external.example.com    |   A form on this page submits to a plain-http URL … Remediation: use https.    |
|     partner   off-scope   | [o Medium]  Content-Security-Policy header missing   demo-shop.test/ · CWE-693 |
+---------------------------+--------------------------------------------------------------------------------+
```

The Sites tree groups discovered URLs under their origin; each node carries a worst-severity chip
(triangle High danger, half-disc Medium warning, disc Low info, ring Info neutral) and off-scope links
are shown in secondary text marked "off-scope" — seen, never requested. The profile picks the
intercepting proxy or the spider; the primary button starts or stops it (Stop halts within a second)
and, while a spider runs, a progress bar shows pages fetched/queued and findings. The scope +
authorised-use banner and the proxy/CA helper show only while a review runs. Alerts are grouped High →
Info; each is a card with the severity chip, the URL and parameter, confidence, the CWE, a one-line
description, the redacted evidence and the remediation. Report export writes the same, as HTML or JSON,
to the exports folder. A non-local target is confirmed in a dialog that names the origin before the
spider starts.

| State | Headline | Body |
|---|---|---|
| First run | No alerts yet | Alerts from the passive checks appear here as pages are observed. (Sites empty; "Nothing observed yet. Start the proxy and browse, or run the spider.") |

**F11. System** — padding 0; the toolbar, a note, five tiles and three live cards (180 high; they step aside
below 820 px of height) on top; the sections list 220 wide on the left and the selected section on the right.
Read-only: it reads what Windows reports about this computer and sends and stores nothing.

```
| [Refresh]  Copy report  Export…  | Show serial numbers and IDs [ off ]                Read at 08:41 · 136 facts |
| (i) Read from this computer only. TerraScope sends none of this anywhere and does not store it; …            |
| COMPUTER         WINDOWS            PROCESSOR          MEMORY           UP FOR                              |
| DESK-PC          Windows 11 Pro     Core i7-1165G7     32 GB            2 d 6 h                             |
| Lenovo ThinkPad  24H2 (build …)     Intel · 4 cores …  12.8 GB in use   since 28 Sep 2026, 05:23            |
| [Processor load 21 % ▬▬▭▭▭]  [Memory in use 40 % ▬▬▭▭]  [Storage  C: Windows ▬▬▬▭  384 GB free of 953 GB] |
+-------------------+------------------------------------------------------------------------------------------+
| Operating system  | Network adapters                              [ Search every fact, e.g. serial, MAC… ]   |
| Computer          | +- Wi-Fi --------------------------------------------------------------------------+   |
| Processor         | | Device          Intel(R) Wi-Fi 6 AX201 160MHz                                    |   |
| …                 | | IPv4 address    192.168.1.42/24                                                  |   |
```

Sections, in this order and only when they have facts: Operating system, Computer (with Motherboard and
BIOS), Processor, Memory (overview, then one card per module), Storage (disks, then volumes), Graphics
(adapters, then displays), Network adapters (connected first), Security (antivirus, firewall, UAC, Secure
Boot), Battery & power, TerraScope & Java. Each group is a card of label/value rows; right-click a value
to copy it. Search matches labels and shown values across every section and lists the matching rows
grouped by section and card; Esc clears it. Serial numbers, the system UUID, the Windows product ID and
the registered owner are masked `••••••••` (Consolas, secondary) until the switch is on, and Copy and
Export write them as "(hidden)" while it is off. The meters are 8 high, `-ts-n700` on `-ts-n100`, and turn
`-ts-warning` from 90 %. Processor and memory load refresh every 2 seconds while the screen is shown.

| State | Headline | Body |
|---|---|---|
| Loading | Reading this computer's details (a few seconds) | — |
| Partial | (warning note) | "Windows Management Instrumentation did not answer within 30 seconds, so hardware details are missing. What the Java runtime knows is shown instead." |
| Search finds nothing | Nothing matches "…" | Try another word, such as the name of a device, a model number or an address. Hidden serial numbers and IDs are not searched. |

**F12. Processes** — padding 0; a toolbar with [Processes | Performance], search, *Group by program*,
the summary, Pause and End process (danger); the Analysis card (two findings, *Show all n*); the
process table (dense, sorted by CPU) with a 360-wide detail drawer on selection.

```
| [*Processes*|Performance] [Search name, path, user or PID] Group by program [off]   69 processes · processor 24 % · memory 43 %  Pause  (x End process) |
| Analysis · 4 findings                                                                                    Show all 4 |
| /!\ Visual Studio Code keeps using more memory: +288 MB in 3 minutes                                            Show |
| NAME                       PID   USER    CPU    MEMORY      I/O     GPU  NETWORK    THREADS  HANDLES |
| Google Chrome  chrome.exe  6100  alex   4.1 %   275 MB  57.5 KB/s   0 %  14              52    2 210 |
```

Numbers are mono, right-aligned; CPU below 10 % has one decimal. A finding is a warning (triangle,
`-ts-warning`) or information (i, `-ts-info`), always with its words. The drawer: name, file name and
PID; six figures; Process (started, processor time, working set, committed, user, parent by name);
Program file (path, company, product, version, signature after *Check signature*, *Show in Explorer*);
Network (each connection on two lines: endpoints mono, then "TCP · Listening · every network");
Analysis about this process; End process. A group row's drawer lists its processes by CPU instead.

Performance: the resources 260 wide on the left (name, value, 22-high sparkline; selected like a nav
item); on the right the title, a legend for two series, a 60-second chart (2 px lines, three grid
lines, y axis on the right, crosshair + tooltip on hover), the figures in three columns, and for the
processor one small chart per logical processor. One series: `-ts-viz-1`. Two series: in (read,
received) `#3D7BB0` (`Palette.CHART_IN`, the nearest step of viz-2's hue that passes the chart
palette checks) and out (write, sent) `-ts-viz-1`.

| State | Headline | Body |
|---|---|---|
| Starting | Reading the processes | — |
| Not available | Processes cannot be read | The Windows functions that list processes are not available on this computer. |
| Nothing stands out | (Analysis card) | Nothing stands out right now. TerraScope keeps watching processor, memory, disk and network use while this screen is open. |
| End | End Google Chrome? | It stops at once. Anything unsaved in it is lost, and it does not get a chance to tidy up. Close it normally if you can. [Cancel] [End process] |

**F13. Intrusion detection** — padding 0; a toolbar with [Alerts | Rules], the adapter, Start watching
(primary; Stop while watching), Analyse file…, the state and Export…; on Alerts a note on what it
can see, five tiles (packets inspected, packets per second, alerts, high, rules in use), the severity
filter and search, and the alert table with a 380-wide drawer.

```
| [*Alerts*|Rules] [Wi-Fi v] [> Start watching] Analyse file…                 o Watching Wi-Fi since 11:41  Export… |
| (i) TerraScope only listens: it never blocks or changes traffic. It sees this computer's own traffic and …      |
| SEVERITY     LAST SEEN  ALERT                                   SOURCE              DESTINATION     COUNT CATEGORY  |
| [▲ High]     11:41:06   A second DHCP server is handing out …   192.168.1.70:67     F2:6D:…:3E          1 Network … |
| [◐ Medium]   11:41:03   Password sent in plain text (FTP)       192.168.1.42:52011  192.168.1.10:21     1 Potential |
```

Severity chips as in the Web check: triangle High danger, half-disc Medium warning, disc Low info, ring
Information neutral; sorted by severity, then last seen. The drawer: chips (severity, category); the
endpoints in mono; protocol, how often and when, rule or detector id; WHAT WAS SEEN (mono, sunken,
masked, with a note when something was masked); WHAT TO DO; THE RULE (mono) or HOW IT WAS FOUND; Mute
this alert / Unmute; Copy rule. Rules page (max 980 wide): a Rule sets card (import help, one row per
set with its counts, Remove for imported sets, a switch, "Show skipped rules" listing line, sid and
reason) and a Behavioural detectors card (name, description, switch).

| State | Headline | Body |
|---|---|---|
| Not watching, no alerts | Watch your network for intrusions | Start watching to inspect traffic as it passes, with TerraScope's rules, any Suricata rules you import and five behavioural detectors. Or analyse a saved capture file. [Start watching] [Analyse a capture file] |
| Watching, no alerts | No alerts yet | TerraScope is inspecting every packet. Alerts appear here the moment a rule or a detector matches. |
| Filter hides all | No alert matches | Choose another severity or clear the search. |

## G. 3D moments

All scenes reuse geometry the spike rendered on the target machine.

| Topic | Rule |
|---|---|
| Availability | check `Platform.isSupported(ConditionalFeature.SCENE3D)`; when false build no 3D node: `node()` is a top-down `Canvas`, same layout and colours |
| Host | `SubScenePane`, `SceneAntialiasing.BALANCED`, fill `#FBFAF8`, `renderScale` = snapshot scale |
| Lights | ambient `#9E9E9E`; key directional `#807C75`, direction (0.45, 0.80, 0.40); fill directional `#1C1D1F`, direction (-0.6, 0.3, -0.5) |
| Draw order | ground decals (`DepthTest.DISABLE`) first, then links, nodes, pulses; one translucent, mouse-transparent group **last** |
| Materials | alpha only in textures; fades use 12 cached steps; lit shapes change `radius`, never `Scale`; links are one prism mesh |
| Labels | 2D overlay, at most 40, `LabelProjector.Fast`; `ts-mono` 11 px n900 on n0, radius 4. Gateway label white on `#5B4636` (8.84); hover label white on accent (5.98) |
| Clock | one `AnimationTimer` per scene behind an `AnimationGate`; state is a function of time; `dispose()` stops it |
| Reduced motion | `UserSettings.reducedMotion` or the Windows setting: static pose, changes apply instantly |
| Interaction | pointer interaction is an unproven enhancement; lists and detail panes are the contract |

| Moment | Data shown | Geometry | Idle motion | Interaction | Reduced motion | Budget |
|---|---|---|---|---|---|---|
| **Sign-in hero** `HeroScene` | none, decorative | globe radius 170, tilted 23.4 degrees: opaque core, graticule every 15 degrees, 16 surface hosts joined by lifted arcs, 3 tilted orbit tubes with 7 satellites. Camera pitch -14 | globe turns 6 degrees/s; satellites orbit | none; mouse-transparent | static globe | 30 nodes, 25 000 triangles |
| **Topology** `TopologyScene` | `TopologyGraph`: role, status, `weight` (radius 5 + 6 x weight), `group` (sector); `pulse(from, to, family)` during capture | ground rings at r 120, 220, 320, 420, contact shadows. Gateway at the centre; ring 1: this computer and `GROUP` hubs; hosts on rings 2-4 in their group's sector, 34 apart, stable by id (one group: hosts start on ring 1). Camera pitch -32, yaw 18 | gateway beacon: a ring grows to r 120 in 2.4 s, fading 0.35 to 0, every 6 s ("the map is live"). The camera never drifts | hover: label. Click: select, detail opens. Double-click: activate. Drag: orbit (pitch -10 to -85). Wheel: zoom. Reset view | no beacon, no pulses; active links thicker, refreshed each second; camera cuts | **600 nodes hard cap**, aggregate into `GROUP` above; 40 labels; 200 pulses; 60 fps |
| **Scan progress** `ScanProgressScene` | fraction done. Per device: bearing = position of the address in the range, ring = 1 + (index mod 4), radius = 6 + 0.5 x open ports (max 12), fresh = new material + ripple | tilted disc r 400, 4 range rings, rim, 12 spokes; hub sphere r 13; sweep = 75 degree sector, alpha-gradient texture; blips on 16-unit stems; rim arc (r 394-400) from 0 to fraction x 360 degrees. Camera fixed: pitch -42, yaw -20 | scanning: sweep turns once per 4 s; a blip grows in 0.45 s; a ripple runs r 14 to 60 in 1.2 s (6 pooled). Not scanning: sweep hidden, nothing moves | hover: label. Click: select the device in the list | no sweep, no ripples; rim arc still updates | 254 blips, cluster above; 60 fps |
| **Live capture** `TrafficScene` | `FlowSample` ticks (at most 10 per second): who talks to whom, how much, which family | this computer at the centre; peers on ring 1 (r 120, private) and ring 2 (r 220, public), bearing = stable hash of the address, radius by share of bytes in the last 10 s. A link leaves after 10 s of silence. One pulse per active link per tick, family colour | none; a quiet network is a still picture. Stopped: frozen | hover: address and rate. Click: display filter `ip.addr == <address>` | no pulses; active links thick, rate label each second | 40 peers (rest in one "Other" hub), 80 pulses; pulses pause while the packet list needs over 16 ms per frame |
| **Signal map** `SignalScene` | nearby Wi-Fi networks of the latest survey | this computer (box) at the centre; one ring per 10 dB from -50 to -90 dBm, a network's distance from its strongest radio's signal (stronger = closer); bearing = stable hash of that radio's BSSID; the connected network in front, joined to the centre, labelled "yours". Colour = band of the strongest radio (2.4 GHz `#A85A38`, 5 GHz `#5C85A3`, 6 GHz `#1F6B69`); shape = protection: sphere WPA2 or better, three-sided prism WEP/WPA, sphere with a hollow ground ring open. Camera fixed: pitch -40, yaw 18 | none; a new survey moves markers, nothing else moves | hover: label. Click: select, drawer opens | same (there is no motion) | 40 networks, the strongest |
| **Dashboard card** | known devices at a glance | `TopologyScene.setCompact(true)`, 336 x 220, gateway label only | none; `play()` is never called | click opens Topology | same | no timer |

Materials (`Palette`). Lit = diffuse + specular `#595959`, power 24. Unlit = diffuse and specular `#000000`, colour in the self-illumination map.

| Role | Shape and redundant cue | Diffuse | Specular | Self-illumination | On backdrop |
|---|---|---|---|---|---|
| Gateway, group hub | sphere r 16 / r 9, label always on | `#5B4636` | `#595959` | none | 8.47 |
| This computer | box 16, label "You" always on | `#36566F` | `#595959` | none | 7.40 |
| Host, online | sphere | `#7C8456` | `#595959` | none | 3.80 |
| Host, new | sphere + ground ring `#B85C3A` + "NEW" in label | `#A04A2C` | `#595959` | none | 5.73 |
| Host, offline or unknown | sphere at 0.6 x radius + hollow ground ring | `#6A655D` | `#000000` | none | 5.54 |
| Selected | own shape + halo + ground ring | own | `#595959` | own colour at 55 % brightness; halo `#B85C3A` alpha 0.22; ring `#B85C3A` | 4.34 |
| Hovered | proxy sphere, 1.12 x radius | `#B85C3A` | `#595959` | `#5A2A1A` | 4.34 |
| Link; active link, backbone | prism r 0.7; r 1.5 | `#000000` | `#000000` | `#8C867C`; `#524E47` | 3.46; 7.92 |
| Packet pulse | sphere r 2.2, 8 divisions | `#000000` | `#000000` | WEB `#A85A38`, UDP `#5C85A3`, LINK `#35221D`, TCP `#243C4C`, CONTROL `#1F6B69`, SECURE `#414918`, NAMES `#AD851F`, OTHER `#8C867C` | 3.27 or more |
| Rings, spokes, orbit tubes; radar disc | annulus, tube; sector | `#000000` | `#000000` | `#CFC9BE` (radar rim `#8C867C`); `#F6F4F0` | decorative |
| Beacon, ripple, progress arc | annulus | `#000000` | `#000000` | `#B85C3A`, alpha through the texture | 4.34 |
| Radar sweep | 75 degree sector | `#FFFFFF` + diffuse map `#7C8456`, alpha 0 to 0.55 | `#000000` | leading edge `#7C8456` | decorative |
| Globe core | sphere, own lights (ambient `#DBDBDB`, key `#292929`) | `#F6F4F0` | `#000000` | none | surface |
| Globe wireframe | prisms r 0.55 | `#000000` | `#000000` | `#ABA59B` equator and every 90 degrees; `#CFC9BE` elsewhere | decorative |
| Contact shadow | ground quad, 2.6 x radius | `#FFFFFF` + radial texture `#5B4636`, alpha 0.42 to 0 | `#000000` | none | decorative |

Status colours in 3D: worst pair dE00 10.3 (online against new, deuteranopia); ring, size and label also differ.

## H. Motion in the 2D UI

| Tier | Duration | Interpolator | Used for |
|---|---|---|---|
| Small | 150 ms | `SPLINE(0.2, 0, 0, 1)` | switch thumb, tooltip fade, inline "Saved" |
| Medium | 220 ms | same | drawers, sidebar collapse, toast enter, dialog (fade + 8 px rise) |
| Large | 320 ms | same | sign-in to shell, camera moves |
| Screen change | 120 ms | linear | cross-fade of the content area only |
| Exit | 0.75 x entry | `SPLINE(0.4, 0, 1, 1)` | everything that leaves |

- One property at a time: opacity, position (8 px at most) or size. No bounce, overshoot or stagger.
- **Never animated:** hover and press fills, focus rings, rows inserted, removed or reordered, packet auto-scroll,
  numbers, selection, filter validity, tints, hex highlight, column resizing, terminal output, any text.
- Permitted loops: the capturing disc (opacity 1 to 0.35 to 1, 1600 ms), indeterminate progress, the spinner.
- Reduced motion: durations 0 except opacity fades (120 ms at most); loops become a static mark and a word.
- Live numbers update at most once per second; the packet list in batches of 50 ms or more.

## I. Icons

Ikonli 12.4.0: `ikonli-javafx` + `ikonli-feather-pack`, no other pack. `new FontIcon("fth-name")`, styled with
`-fx-icon-color` and `-fx-icon-size`. Default `-ts-icon`; `-ts-text` when selected; `-ts-text-on-accent` on fills.
An icon stands alone only in toolbars, with tooltip and `accessibleText`. Glyphs and state marks (B5) are paths.

| Use | Icons (`fth-` prefix) |
|---|---|
| Navigation | grid (Dashboard), crosshair (Scanner), activity (Capture), shield (Intrusion detection), share-2 (Topology), wifi (Nearby networks), globe (Web check), monitor (System), cpu (Processes), terminal, clock (History & Devices), settings (Account & Settings), chevrons-left, chevrons-right, user |
| Actions | play, square (stop), refresh-cw, download, folder, save, filter, copy, edit-2, trash-2, plus, x, check, more-horizontal, sliders, corner-down-right (insert command), log-out, search |
| Disclosure | chevron-right, chevron-down, arrow-right, arrow-up-right (sent), arrow-down-left (received), sidebar |
| Status | check-circle, alert-triangle, alert-circle, info, lock, eye, eye-off, shield |
| Devices | radio (gateway), monitor, smartphone, printer, server, hard-drive, tv, cpu, globe (internet), help-circle (unknown) |
| Network | wifi, wifi-off, link-2 (wired), repeat (loopback), hash (port), package (packet), layers, link (conversation) |
| Map and data | map-pin (show on map), zoom-in, zoom-out, rotate-ccw (reset view), tag (labels), database, file-text |

Brand mark, 24 px, drawn as paths: 1.5 px n900 circle, four 3 px ticks, 4 px `-ts-accent-mark` centre dot.

## J. Microcopy

Voice: calm, plain, sentence case; no exclamation marks, no "Oops". Say what happened, then what to do. Numbers
carry units. Say "you", "this computer", "device" (not host), "connection" (not interface).

| Area | Action labels |
|---|---|
| Scan | Start scan / Stop / Compare with previous / Export… |
| Capture | Start capture / Stop capture / Open capture… / Save capture as… / Apply / Clear / Follow stream |
| Hand-offs | Open in Terminal / Scan this device / Show on map / Filter capture |
| Devices, map | Rename / Mark as known / Copy address / Reset view |
| Account | Sign in / Create account / Sign out / Change password / Export my data / Delete my data… / Delete my account… |

| Empty state | Headline | Body | Button |
|---|---|---|---|
| Dashboard | Nothing recorded yet | Run a scan or a capture and what TerraScope learns will collect here. | Scan my network |
| Scanner | Ready to scan | Your network is filled in as the target. Start the scan to see which devices answer. | Start scan |
| Capture | Nothing captured yet | Choose a connection and start a capture, or open a capture file. | Start capture |
| Capture, no driver | Packet capture needs Npcap | Npcap is a free driver that lets apps read network traffic. Install it, then come back. | Check again |
| Topology | Your map is empty | Devices appear here as scans and captures find them. | Scan my network |
| Terminal | PowerShell could not be started | TerraScope looked for powershell.exe. Set the path in Settings, Engines. | Open settings |
| History & Devices | Nothing here yet | Every scan, capture and device is remembered here. | Scan my network |

No match: "Nothing matches "brother". Check the spelling, or search by address or MAC." Errors, same pattern:
"192.168.1.300" is not an address. Each part must be 0 to 255.

**First-run acknowledgement** (once per account, modal, no Esc; "Continue" is primary and disabled until ticked):

> **Before you scan**
>
> TerraScope sends probes to devices and can read the traffic on a network.
>
> Only use it on networks you own, or where you have clear permission to test. Scanning or capturing on someone
> else's network can be against the law and can disturb the devices on it.
>
> [ ] I will only scan or capture on networks I own or am authorised to test.
>
> You will be asked again before scanning any address on the public internet.
>
> `[ Sign out ]` `[ Continue ]`

Public target, every time: **"Scan a public address?"** "203.0.113.10 is on the public internet, not on your local
network. Continue only if this address is yours or you have permission to test it." `[ Cancel ]` `[ Scan 203.0.113.10 ]`

**What an account records** (Privacy & recording): "Your account remembers what the tools find, so the dashboard,
the map and your history can show it. It all stays on this computer. You can switch any part off, export
everything, or delete everything."

| Switch (`UserSettings`) | Default | Text under the switch |
|---|---|---|
| Scans (`recordScans`) | On | Targets, devices found, open ports, services and findings. |
| Device inventory (`recordDevices`) | On | One entry per device seen: address, MAC, vendor, name, open ports, first and last seen. |
| Capture summaries (`recordCaptureSummaries`) | On | Counts, protocol mix, top talkers and duration of each capture. Never the packets themselves. |
| Nearby Wi-Fi networks (`recordWifi`) | On | Names, signal and security of nearby Wi-Fi networks. Nothing is sent to them. |
| Web reviews (`recordWebScans`) | On | Web targets you reviewed, the findings, and redacted request/response evidence. Nothing leaves this computer. |
| Tool usage (`recordUsage`) | On | Which tool you used, when, and for how long. |
| Terminal commands (`recordTerminalCommands`) | **Off** | The text of commands you run. Off by default because commands can contain passwords. |

Fixed note with lock icon: "Packet contents are never recorded. A capture is kept only when you save it as a file,
in the place you choose." Switching Terminal commands on asks: "Commands you type, including anything secret in
them, will be stored in your account on this computer." `[ Cancel ]` `[ Record commands ]`.
Delete my data names what goes ("42 scans, 31 devices, 12 capture summaries and your usage history"), says
"This cannot be undone." and asks the user to type DELETE.

## K. Accessibility checklist

- [ ] Text is 4.5:1 or better on its real background; large text and essential marks 3:1. Use only the pairs of B.
- [ ] `-ts-n500` and `-ts-accent-mark` are never text. `-ts-text-secondary` never sits on n200, a tinted row or a selected row.
- [ ] Every status shows a shape and a word; every protocol row and chart series its glyph and name. Deltas are words.
- [ ] Every action works from the keyboard, in reading order; the slate ring is never clipped.
- [ ] Dialogs trap focus, close on Esc (except first run) and return focus to the control that opened them.
- [ ] Every control, icon-only button and 3D scene has `accessibleText`.
- [ ] Nothing is reachable only through a 3D view, a tooltip, a hover state or a toast.
- [ ] Pointer targets are 28 x 28 or larger (24 x 24 inside rows). Text never clips: ellipsis plus tooltip.
- [ ] Reduced motion is honoured: no loops, no 3D idle motion, static equivalents. Nothing flashes.
- [ ] Each screen is snapshot-checked at scale 1 and 2, and on a real 125 % and 150 % display before release.
- [ ] With a Windows contrast theme active: tints off, hairlines n900, 3D replaced by the 2D view.
- [ ] Count the terracotta: more than one solid terracotta control on a screen is a defect.
