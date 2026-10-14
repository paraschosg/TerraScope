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
| Packet capture | Npcap through pcap4j for the driver only; own dissectors, filter and pcap I/O (§9) |
| Terminal | JediTerm widget in a `SwingNode` over a pty4j ConPTY running Windows PowerShell (§9) |
| Scanning | built-in pure-Java engine + optional engine driving the locally installed `nmap.exe` |
| Tests | JUnit 5 |

No dependency-injection framework, no Lombok, no reflection magic, no WebView.

## 2. Package map and ownership

Base package `com.terrascope`. **Every package has exactly one owner.** During parallel work an
owner edits only files inside its own packages (plus its own tests and resources).

| Package | Purpose | Owner |
|---|---|---|
| `com.terrascope` | `Launcher`, `App`, `Wiring` (§10) | foundation |
| `core` | `AppContext`, `AppPaths`, `EventBus`, `Events`, `Fx`, `Threads` | foundation |
| `model.*` | immutable records shared by everyone (`account`, `scan`, `capture`, `inventory`, `insights`, `net`, `topology`, `wifi`, `web`, `system`, `process`, `ids`) | foundation |
| `service` | service **interfaces** — the contracts | foundation |
| `demo` | in-memory sample services + believable sample data (`-Dterrascope.demo=true`) | foundation |
| `dev` | `SnapshotHarness`, `Shots` and the kit gallery | foundation |
| `ui.kit` | shared controls, icons, theme loading | foundation |
| `ui.shell` | main window, sidebar, navigation, status bar, toasts | foundation |
| `data`, `auth`, `insights` | SQLite and migrations, accounts and settings, recorder, history, inventory, export, insights | **accounts-data** |
| `scan` (+ `builtin`, `nmap`, `spec`, `probe`, `findings`, `names`, `os`, `net`, `data`, `job`) | built-in engine, nmap engine, target/port specs, service probes, findings, network information | **scan-engine** |
| `capture` (+ `npcap`, `dissect`, `filter`, `store`, `analysis`, `pcap`) | live capture over Npcap, own dissectors, display filter, packet store, statistics and streams, pcap I/O | **capture-engine** |
| `terminal` | embedded PowerShell | **terminal** |
| `wifi` | passive Wi-Fi survey: Native Wifi API through FFM, `netsh` fallback, information elements | **nearby** |
| `web` (+ passive rules, intercepting proxy, spider, local CA) | passive web-application review: intercepting HTTP(S) proxy, scope-locked spider, passive checks, manual resender, report export | **web** |
| `system` | facts about this computer: one read-only PowerShell/CIM script, the JVM, `GetTickCount64` through FFM | **system** |
| `processes` | processes and performance: `NtQuerySystemInformation`, `GetSystemTimes`, `K32GetPerformanceInfo`, PDH counters, TCP/UDP owner tables, version resources (FFM); the analyzer | **processes** |
| `ids` (+ `packet`, `rules`, `detect`) | home intrusion detection: own capture session through `CaptureService`, frame decoder, Suricata-rule parser and matcher with an Aho–Corasick prefilter, flow table, thresholds, behavioural detectors, alert folding and redaction | **ids** |
| `fx3d` (+ `kit`, `hero`, `topology`, `radar`, `traffic`, `map`, `signal`) | the five 3D scenes and their 2D fallbacks | **fx3d** |
| `ui.auth`, `ui.dashboard`, `ui.account` | sign-in, dashboard, account & settings | **ui-home** |
| `ui.scan` | scanner screen | **ui-scan** |
| `ui.capture` | capture screen | **ui-capture** |
| `ui.topology`, `ui.history`, `ui.terminal` | topology, history & devices, terminal screen | **ui-explore** |
| `ui.nearby` | nearby networks screen | **nearby** |
| `ui.web` | web check screen | **web** |
| `ui.system` | system screen | **system** |
| `ui.processes` | processes screen | **processes** |
| `ui.ids` | intrusion detection screen | **ids** |

Resources mirror packages: `src/main/resources/com/terrascope/<package>/…`. The global theme is
`src/main/resources/com/terrascope/ui/kit/theme.css` (foundation). A screen may ship its own
stylesheet next to its classes and must only use the `-ts-*` tokens, never raw hex.

Tests mirror the packages under `src/test/java`; `com.terrascope.integration` (tests only) drives
the real `Wiring.production()` context end to end (§7).

### Stubs made the merge trivial

All modules and screens are built and merged; no stub is left. During the parallel work the
foundation created **every class that is referenced across module boundaries** in its final
location, as a compiling stub:

- the four module factories (§10): `data.DataModule`, `scan.ScanModule`, `capture.CaptureModule`,
  `terminal.TerminalModule` — the stubs throw until the module is built; classes behind a factory
  are internal to their package;
- the seven screens `ui.dashboard.DashboardView`, `ui.scan.ScannerView`, `ui.capture.CaptureView`,
  `ui.topology.TopologyView`, `ui.terminal.TerminalView`, `ui.history.HistoryView`,
  `ui.account.AccountView`, plus `ui.auth.SignInView` and `ui.auth.AuthorizedUseNotice`;
- the four 3D scenes `fx3d.HeroScene`, `TopologyScene`, `ScanProgressScene`, `TrafficScene`.

`Wiring` and the shell reference those classes directly. Owners replaced the stub bodies and
kept the class name, the public constructor and the public methods the foundation declared (adding
is fine). Nobody edits wiring; branches merge without conflicts.

Screens were developed and verified on `Wiring.demo()` and run unchanged on the real engines.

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
| Wi-Fi surveys: per radio heard the name, BSSID, signal, band, channel and protection; at most one per minute | on | `recordWifi` |
| Web reviews: the origins reviewed, the findings and redacted request/response evidence (never credentials) | on | `recordWebScans` |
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
- The Wi-Fi survey is passive: it reads the list of networks the adapter hears (beacons). It never
  connects to a network, never sends anything addressed to one, and never probes devices or ports
  of a network this computer is not part of. A rescan asks Windows to refresh its list, which on
  some adapters sends the standard broadcast probe request every Wi-Fi device sends while it looks
  for networks.
- The web check is passive and for sites the user owns or is authorised to test. It sends **no
  attack payloads**; the spider follows ordinary links and forms and submits nothing crafted. A
  session has an explicit scope: the spider **never** fetches a URL outside it — enforced at the
  HTTP-client layer, off-scope links are recorded as seen but never requested — and the proxy
  records and checks only in-scope exchanges. A non-local target is confirmed every time, by name,
  like a public scan. Requests are rate-limited with bounded concurrency; a global Stop halts within
  a second; page and depth caps bound a spider. The HTTPS-interception CA is generated locally
  (Bouncy Castle), its private key stays in `%USERPROFILE%\.terrascope\web-ca`, and the UI explains
  trusting and removing it. Stored evidence and reports redact Authorization/Cookie headers and
  password fields by default.
- System information is read-only and local. One PowerShell script made only of `Get-*` queries (CIM and
  the registry) runs from `System32` with `-EncodedCommand` in an argument list, without administrator
  rights and with a 30-second limit; nothing is sent on the network and nothing is stored. Serial numbers,
  the system UUID, the Windows product ID and the registered owner are marked sensitive: the screen masks
  them, and copies and exports write "(hidden)", until the user switches them on.
- Intrusion detection only listens: it never blocks, changes or sends traffic. Evidence is masked (passwords, cookies, tokens, form secrets) before it leaves the engine; alerts are kept for the session only. Rules a user imports are parsed, never executed; a rule TerraScope cannot run faithfully is skipped with its reason. Pattern matching is bounded per rule and packet, and the decoder never throws on hostile input.
- Process monitoring only reads, except *End process*, which the user confirms in a dialog. The
  service refuses Windows' critical processes and TerraScope itself, and matches the process id with
  its start time so a reused id is never ended. Sampling runs only while the screen is shown.

## 7. Verification

- `dev.SnapshotHarness` renders any registered shot to a PNG with the demo services, without
  showing a window. Screens register shots in `ui.<pkg>.ScreenShots` (found automatically).
  Every UI owner proves its screens with snapshots and looks at them.
- Engines are tested against listeners they start on `127.0.0.1`, live capture on the Npcap
  loopback adapter only, and recorded fixtures (pcap bytes, nmap XML). Tests never touch other
  machines.
- `integration.ProductionFlowTest` runs the real `Wiring.production()` context on a temporary
  home: account, two built-in scans of 127.0.0.1 with history, previous scan and diff, inventory,
  insights, a live loopback capture (skipped without Npcap), sign-out attribution, export and a
  clean close.
- `-Dterrascope.demo=true` runs the whole app on the demo services.

Testing (Git Bash; `tools/mvn.ps1` takes the same arguments in PowerShell):

| Command | What it does |
|---|---|
| `tools/mvn.sh -o -q test` | the default suite, about 1,700 tests, about 3 minutes; tests that need Npcap skip themselves without it |
| `tools/mvn.sh -o -q test -Dterrascope.it=true` | also the slow ones: windows that are shown (terminal on screen, 3D frame rate), nmap end to end against 127.0.0.1, the Argon2 cost timing |
| `tools/mvn.sh -o -q test -Dtest=ProductionFlowTest` | one class |
| `tools/snap.sh list` / `tools/snap.sh <shot\|group\|all> [scale]` | write `.snapshots/<shot>@<scale>x.png`; exit code 2 when a shot failed or came out blank |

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
| Launch | classpath app started from `Launcher`, `--enable-native-access=ALL-UNNAMED`; `mvn package` also builds `target/terrascope-0.1.0-all.jar` (shaded, manifest `Enable-Native-Access: ALL-UNNAMED`); `tools/portable.ps1` wraps it with `jpackage` into a USB-stick app image whose `terrascope.home`, `java.io.tmpdir` and `javafx.cachedir` point at `..\data` next to the program | JNA (pcap4j, pty4j), sqlite-jdbc and the FFM calls (terminal job object, ICMP echo) need it; JavaFX warns "Unsupported JavaFX configuration" on the classpath, which is expected |
| Capture | pcap4j 1.8.2 over Npcap, JNA pinned to 5.19.1 | add `System32\Npcap` to the JNA search path for `wpcap` and `Packet` before the first pcap4j call; a missing driver is a `LinkageError`, not an `Exception`; stop order is `breakLoop` → join → `getStats` → `close` |
| Capture storage | raw bytes in a memory-mapped working file under `<home>\captures` (`DELETE_ON_CLOSE`), per-packet primitive columns in memory (`capture.store`); never retained pcap4j `Packet` objects (2.5 kB each) | capture thread only enqueues; bounded queue of 131,072 packets / 128 MB with a drop counter; one writer thread dissects and appends; UI gets one hand-over per batch |
| Dissection | TerraScope's own decoders for every protocol (`capture.dissect`: Ethernet, loopback, ARP, IPv4/6, ICMP/v6, IGMP, TCP with conversations, UDP, DNS, DHCP, NTP, HTTP, TLS, QUIC, SSH); pcap4j is used only inside `capture.npcap` for the driver and pcapng import | the own decoders allocate almost nothing, never throw on hostile input (fuzzed) and give exact byte offsets |
| Capture files | own pure-Java classic-pcap reader and writer (`capture.pcap`, keeps original length, nanosecond magic) | `PcapDumper` loses original length; `.pcap` files open without Npcap, `.pcapng` needs it |
| Terminal | JediTerm 3.76 Swing widget in a `SwingNode` + pty4j 0.13.13 ConPTY; the shell and everything it starts live in a kill-on-close Windows job object | four mandatory fixes: key-event normalisation, `SetConsoleCtrlHandler(NULL, FALSE)` before spawning, fixed preferred size wrapper, `dispose()` on tab close and in `Application.stop()`. Command lines are read from the screen after the shell has echoed them, never from the keystrokes, so secure prompts are never recorded |
| Scanning | virtual-thread connect scanner with a semaphore, pacing and retries | on Windows a refused connect can arrive late: silence under about 2.1 s is reported `CLOSED_FILTERED`, a refusal `CLOSED` |
| Nmap engine | argument list built by the app, user options through a default-deny allow-list, StAX streaming parser | `-sS`, `-O`, `-sU` need administrator rights; nmap data files are read in place for top ports and MAC vendors |
| 3D | `SubScene` in a resizable host pane, one `AnimationTimer` per scene behind an `AnimationGate` | alpha only in textures; translucent group last; animate `radius`, never `Scale`, on lit shapes; hard cap 600 nodes and 40 labels; check `SCENE3D` and fall back to a 2D canvas |
| Snapshots | window-less `Scene`, `resize` + `applyCss` + `layout` twice, PNG through `PixelReader` | a decorated `Stage` steals the foreground even off-screen: snapshots never show a stage |
| Fonts | Segoe UI, Segoe UI Semibold, Segoe UI Semilight, Consolas — addressed by family name | `FontWeight` does not select Semibold or Light; Cascadia and Segoe UI Variable are not installed |
| Wi-Fi survey | Native Wifi API through `java.lang.foreign`: `WlanOpenHandle`, `WlanEnumInterfaces`, `WlanScan` + ACM scan-complete notification (an upcall stub; at most 4 s), `WlanGetNetworkBssList` (RSN/WPA, BSS Load, HT/VHT/HE/EHT elements parsed by TerraScope), `WlanGetAvailableNetworkList`, `WlanQueryInterface`. Fallback: `netsh wlan show networks mode=bssid`, read by structure in the OEM code page | `netsh` is localised (Greek on the target machine): fields are recognised by indentation, order and value shape, never by label. `ERROR_ACCESS_DENIED` means Windows withholds results because location access is off for desktop apps |
| Icons | Ikonli 12.4.0 with the Feather pack | an invalid icon literal throws at construction: a test instantiates every literal used |
| Web review | intercepting proxy on a loopback socket (CONNECT MITM with on-the-fly leaf certs), spider over the JDK `HttpClient`, passive rules over observed exchanges; no new dependency | the local CA signs leaf certs with Bouncy Castle's ASN.1 (`bcprov` only, no `bcpkix`); the leaf issuer uses the CA subject's exact encoding so PKIX chains; the spider double-checks `ScanScope.allows` before every fetch and never follows a redirect off scope; TLS is inspected with a trust-all handshake for reading only |

## 10. Module factories

`com.terrascope.Wiring` builds the `AppContext` from nine factories. Each factory belongs to its
module's owner; its signature is fixed. Every factory returns its module object, an
`AutoCloseable` whose accessors hand out the services; classes behind it are package-private.

| Factory | Returns | Accessors |
|---|---|---|
| `data.DataModule.create(AppPaths, EventBus)` | `DataModule`: opens and migrates the database, starts the recorder that stores what the bus announces | `accounts()`, `settings()`, `history()`, `inventory()`, `insights()` |
| `scan.ScanModule.create(EventBus, AccountService, SettingsService)` | `ScanModule`: built-in and nmap engines | `scans()`, `network()` |
| `capture.CaptureModule.create(AppPaths, EventBus, AccountService, SettingsService)` | `CaptureModule`: Npcap is loaded on first use; working files of an earlier run are deleted | `captures()` |
| `terminal.TerminalModule.create(EventBus, SettingsService)` | `TerminalModule` | `terminals()` |
| `wifi.WifiModule.create(EventBus, NetworkInfoService)` | `WifiModule`: Native Wifi API (`wlanapi.dll` through FFM), `netsh` when it cannot be loaded or fails; never throws | `wireless()` |
| `web.WebModule.create(AppPaths, EventBus, AccountService)` | `WebModule`: the passive web-review engine; the local CA is created lazily on first use | `webReviews()` |
| `processes.ProcessModule.create()` | `ProcessModule`: native Windows calls through FFM; unavailable (never throws) when they cannot be bound | `processes()` |
| `ids.IdsModule.create(AppPaths, CaptureService, NetworkInfoService)` | `IdsModule`: rules in `<home>\ids`; sessions roll over to a fresh capture every 500 000 packets (1 KB snapshot length) | `ids()` |
| `system.SystemModule.create(AppPaths)` | `SystemModule`: CIM through PowerShell plus the JVM; when the script fails the report says so and shows what Java knows; never throws | `systemInfo()` |

`Wiring.production()` creates them in that order (Wi-Fi, web, system, processes, then intrusion detection last) on `AppPaths.fromSystem()` and registers them
for closing; `AppContext.close()` closes them newest first, so the data module closes last and
still stores the engines' final events. When a factory throws, what was created is closed again
and the exception reaches `App`, which shows "TerraScope could not start" with "Use sample data".
`Wiring.demo()` / `demoSignedIn()` build the same context from the in-memory services in `demo`;
`Wiring.fromSystem()` picks by `-Dterrascope.demo`.

Launch properties (read by `Launcher`/`App`/`AppPaths`): `terrascope.demo=true` sample data;
`terrascope.demo.signedIn=true` with it, the sample user is signed in; `terrascope.home=<folder>`
data folder (default `%USERPROFILE%\.terrascope`); `terrascope.exitAfter=<seconds>` closes the
window by itself (scripts, smoke runs). There is no hook that signs in to a real account.
