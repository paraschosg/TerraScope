# TerraScope — Architecture

TerraScope is a Windows desktop app that combines a network scanner (nmap-like) and a packet
analyser (Wireshark-like) with an embedded PowerShell terminal, per-user accounts that remember
what the tools learned, a light white/grey/earthy UI and purposeful 3D visuals.

This document is the contract between modules. Code that disagrees with it is wrong, or this
document must be changed first.

## 1. Stack

| Concern | Choice |
|---|---|
| Language / runtime | Java 25 (records, sealed types, pattern matching, virtual threads) |
| UI | JavaFX 25.0.4 — controls, graphics (3D via `SubScene`), swing (only to host the terminal) |
| Build | Maven, single module, non-modular (classpath) app started from a plain `Launcher` main |
| Storage | SQLite (`sqlite-jdbc`) in `%USERPROFILE%\.terrascope\terrascope.db`; override with `-Dterrascope.home=` |
| Password hashing | Argon2id (Bouncy Castle) |
| Packet capture | see §9 (decided by spike) |
| Terminal | see §9 (decided by spike) |
| Scanning | built-in pure-Java engine + optional engine driving the locally installed `nmap.exe` |
| Tests | JUnit 5 |

No dependency-injection framework, no Lombok, no reflection magic, no WebView.

## 2. Package map and ownership

Base package `com.terrascope`. **Every package has exactly one owner.** During parallel work an
owner edits only files inside its own packages (plus its own tests and resources).

| Package | Purpose | Owner |
|---|---|---|
| `com.terrascope` | `Launcher`, `App` | foundation |
| `core` | `AppContext`, `AppPaths`, `EventBus`, `Events`, `Fx`, `Threads` | foundation |
| `model.*` | immutable records shared by everyone | foundation |
| `service` | service **interfaces** — the contracts | foundation |
| `demo` | in-memory fake services + believable sample data | foundation |
| `dev` | `SnapshotHarness` and other developer tools | foundation |
| `ui.kit` | shared controls, icons, theme loading | foundation |
| `ui.shell` | main window, sidebar, navigation, status bar, toasts | foundation |
| `data`, `auth`, `insights` | SQLite, accounts, recorder, insights | **accounts-data** |
| `scan` | built-in engine, nmap engine, specs, probes, findings | **scan-engine** |
| `capture` | capture, dissectors, display filter, statistics, pcap I/O | **capture-engine** |
| `terminal` | embedded PowerShell | **terminal** |
| `fx3d` | 3D scenes | **fx3d** |
| `ui.auth`, `ui.dashboard`, `ui.account` | sign-in, dashboard, account & settings | **ui-home** |
| `ui.scan` | scanner screen | **ui-scan** |
| `ui.capture` | capture screen | **ui-capture** |
| `ui.topology`, `ui.history`, `ui.terminal` | topology, history & devices, terminal screen | **ui-explore** |

Resources mirror packages: `src/main/resources/com/terrascope/<package>/…`. The global theme is
`src/main/resources/com/terrascope/ui/kit/theme.css` (foundation). A screen may ship its own
stylesheet next to its classes and must only use the `-ts-*` tokens, never raw hex.

### Stubs make the merge trivial

The foundation creates **every class that is referenced across module boundaries** in its final
location, as a compiling stub:

- the four module factories (§10): `data.DataModule`, `scan.ScanModule`, `capture.CaptureModule`,
  `terminal.TerminalModule` — the stubs throw until the module is built; classes behind a factory
  are internal to their package;
- the seven screens `ui.dashboard.DashboardView`, `ui.scan.ScannerView`, `ui.capture.CaptureView`,
  `ui.topology.TopologyView`, `ui.terminal.TerminalView`, `ui.history.HistoryView`,
  `ui.account.AccountView`, plus `ui.auth.SignInView` and `ui.auth.AuthorizedUseNotice`;
- the four 3D scenes `fx3d.HeroScene`, `TopologyScene`, `ScanProgressScene`, `TrafficScene`.

`Wiring` and the shell reference those classes directly. Owners **replace the stub bodies** and
keep the class name, the public constructor and the public methods the foundation declared (adding
is fine). Nobody edits wiring; branches merge without conflicts.

Until the engines are merged, screens are developed and verified on `Wiring.demo()`.

If an owner needs a change outside its packages (a new model field, a new dependency, a new
token) it does not make it. It works around it locally and reports it as an *integration request*.

## 3. Runtime rules

1. **The JavaFX Application Thread only renders.** No I/O, no JDBC, no sockets, no process
   spawning, no dissection of more than one packet on it.
2. **Services are thread-safe and never touch JavaFX.** They call listeners on background
   threads. UI code hops with `Fx.run(...)` / `Fx.later(...)`.
3. **High-volume data is batched.** Packets reach the UI at most every ~50 ms as a list; tables
   are virtualised and backed by indexable stores, never by one JavaFX node per packet.
4. **Everything long-running is cancellable** and everything that owns a thread, process, native
   handle, timer or `AnimationTimer` has `close()`/`dispose()` and is released when its view is
   hidden or the user signs out.
5. **Blocking work uses virtual threads** (`Threads.io()`), CPU work a small platform pool.
6. **Errors are values at the boundary.** Services throw the checked exceptions declared in
   `service`; the UI turns them into calm, specific messages (what happened, what to do).
7. **Events** (`EventBus`) announce facts (`ScanFinished`, `CaptureStopped`, `SignedIn`, …). They
   are delivered in order on a dispatcher thread. Per-packet data never goes through the bus.

## 4. Data flows

```
Scanner screen ──start──▶ ScanService ──listener──▶ Scanner screen (live hosts, progress)
                               │
                               └─ EventBus: ScanStarted / ScanFinished(result)
                                        │
                     Recorder (data) ◀──┘  saves scan, updates device inventory, logs activity
                                        │
                     InsightsService ◀──┘  dashboard numbers, findings, "new devices"
```

Capture is the same shape: `CaptureService` → `CaptureListener` batches to the screen;
`CaptureStarted/CaptureStopped(summary)` on the bus → recorder stores the **summary** (counts,
protocol mix, top talkers, duration) — never packet payloads. A capture file is kept only when
the user saves it.

The topology screen reads devices from `InventoryService`, listens for `HostDiscovered` and, when
a capture is running, for aggregated `TrafficTick` events (at most 10 per second).

## 5. Accounts and what an account records

Accounts are local to this computer (SQLite). `AccountService` is an interface so a sync server
can be added later without touching the UI.

- Passwords: Argon2id, per-user random salt, parameters stored with the hash; `char[]` in APIs,
  wiped after use. Sign-in is rate-limited (lockout window after repeated failures).
- A user only ever sees their own rows. Every table that holds user data has `user_id`.

| Recorded | Default | Setting |
|---|---|---|
| Scans: targets, hosts, ports, services, findings | on | `recordScans` |
| Device inventory built from scans | on | `recordDevices` |
| Capture **summaries** (counts, protocol mix, talkers) | on | `recordCaptureSummaries` |
| Tool usage (which tool, when, how long) | on | `recordUsage` |
| Terminal command text | **off** (commands can contain secrets) | `recordTerminalCommands` |
| Packet payloads | never automatically | — |

The account screen explains this in plain language, exports everything as JSON and deletes
everything on request.

## 6. Safety rules (non-negotiable)

- First run per account: the user acknowledges they will only scan or capture on networks they
  own or are authorised to test. Scans of public (non-RFC1918) targets show a confirmation that
  names the target.
- Polite defaults: bounded concurrency and rate, a hard cap on expanded targets per scan.
- External programs are started with an **argument list**, never a shell string. User-supplied
  nmap arguments pass an allow-list; options that write files, read target lists, load scripts
  from paths or change data directories are rejected.
- TLS inspection uses a trust-all manager **only** to read certificates; it never sends data.
- No probing technique that attempts logins, exploits, or denial of service. Banner reading and
  protocol handshakes only.
- SQL uses prepared statements only. File exports go only where the user chose.

## 7. Verification

- `dev.SnapshotHarness` renders any screen to a PNG with the demo services, without a human.
  Every UI owner proves its screens with snapshots and looks at them.
- Engines are tested against listeners they start on `127.0.0.1` and against recorded fixtures
  (pcap bytes, nmap XML). Tests never touch other machines.
- `-Dterrascope.demo=true` runs the whole app on the demo services.

## 8. Conventions

- Records for data, sealed interfaces for closed sets, `Optional` for absent returns (never for
  fields or parameters), `List.copyOf` at boundaries, no nulls in collections.
- Public types in `service` and `model` carry Javadoc that states threading and units.
- Times are `Instant`/`Duration`; sizes are bytes as `long`; addresses are strings in canonical
  form plus typed helpers.
- Names say what things are: `ScanJob`, `PacketStore`, `DeviceInventory`. No `Manager`/`Helper`/`Util`
  grab-bags.

## 9. Technology decisions from the spikes

Each decision was proven on the target machine (Windows 11, JDK 25.0.4.1, not elevated). The
evidence, the traps and the reusable code are in `.spikes/<name>/FINDINGS.md` (not in git).

| Area | Decision | Must know |
|---|---|---|
| Launch | classpath app, `--enable-native-access=javafx.graphics,ALL-UNNAMED` | JNA (pcap4j, pty4j), sqlite-jdbc and the terminal's FFM call need it |
| Capture | pcap4j 1.8.2 over Npcap, JNA pinned to 5.19.1 | add `System32\Npcap` to the JNA search path for `wpcap` and `Packet` before the first pcap4j call; a missing driver is a `LinkageError`, not an `Exception`; stop order is `breakLoop` → join → `getStats` → `close` |
| Capture storage | raw bytes in slabs plus index arrays, never retained pcap4j `Packet` objects (2.5 kB each) | capture thread only enqueues; bounded queue ≥ 65,536 with a drop counter; dissector thread batches; UI gets one hand-over per batch |
| Dissection | TerraScope's own decoders for every protocol; pcap4j is used only for the driver and pcapng import | the own decoders allocate almost nothing, never throw on hostile input (fuzzed) and give exact byte offsets |
| Capture files | own pure-Java classic-pcap reader and writer (keeps original length, nanosecond magic) | `PcapDumper` loses original length; files open without Npcap |
| Terminal | JediTerm 3.76 Swing widget in a `SwingNode` + pty4j 0.13.13 ConPTY | four mandatory fixes: key-event normalisation, `SetConsoleCtrlHandler(NULL, FALSE)` before spawning, fixed preferred size wrapper, `dispose()` on tab close and in `Application.stop()` |
| Scanning | virtual-thread connect scanner with semaphore, pacing and retries | on Windows a refused connect cannot be told from a timeout below about 2.1 s: report `CLOSED_FILTERED` |
| Nmap engine | argument list built by the app, user options through a default-deny allow-list, StAX streaming parser | `-sS`, `-O`, `-sU` need administrator rights; nmap data files are read in place for top ports and MAC vendors |
| 3D | `SubScene` in a resizable host pane, one `AnimationTimer` per scene behind an `AnimationGate` | alpha only in textures; translucent group last; animate `radius`, never `Scale`, on lit shapes; hard cap 600 nodes and 40 labels; check `SCENE3D` and fall back to a 2D canvas |
| Snapshots | window-less `Scene`, `resize` + `applyCss` + `layout` twice, PNG through `PixelReader` | a decorated `Stage` steals the foreground even off-screen: snapshots never show a stage |
| Fonts | Segoe UI, Segoe UI Semibold, Segoe UI Semilight, Consolas — addressed by family name | `FontWeight` does not select Semibold or Light; Cascadia and Segoe UI Variable are not installed |
| Icons | Ikonli 12.4.0 with the Feather pack | an invalid icon literal throws at construction: a test instantiates every literal used |

## 10. Module factories

`com.terrascope.Wiring` builds the `AppContext` from four factories. Each factory belongs to its
module's owner; its signature is fixed.

| Factory | Returns |
|---|---|
| `data.DataModule.create(AppPaths, EventBus)` | accounts, settings, history, inventory, insights, and the recorder that stores what the bus announces |
| `scan.ScanModule.create(EventBus, AccountService, SettingsService)` | scan service and network information |
| `capture.CaptureModule.create(AppPaths, EventBus, AccountService, SettingsService)` | capture service |
| `terminal.TerminalModule.create(EventBus, SettingsService)` | terminal service |

`Wiring.demo()` builds the same context from the in-memory services in `demo`.
