# TerraScope

TerraScope is a Windows desktop app for looking at networks you are responsible for. It combines:

- a **home intrusion detection system** (like Suricata): Suricata-compatible rules, including
  imported Emerging Threats Open rules, plus detectors for ARP spoofing, rogue DHCP servers,
  port scans, malware-style beaconing and DNS tunnelling, with passwords masked in the evidence;
- a **network scanner** (like Nmap): which devices answer, which ports are open, what runs on
  them, with findings such as "Telnet is open" or "Certificate has expired". It has its own
  built-in engine and can also drive an installed Nmap;
- a **packet analyser** (like Wireshark): live capture through Npcap, a packet list with display
  filters, a protocol tree and hex view, statistics and "follow stream"; it opens and saves
  `.pcap` files;
- a **nearby networks** survey: the Wi-Fi networks this computer can hear, with their security,
  signal, band and channel, how crowded each channel is, a 3D signal map, an evil-twin check and an
  experimental signal-activity (motion) readout for your own link. It only listens;
- a **web check**: a passive, scope-locked review of web applications you own (an intercepting
  proxy and a spider, with findings and an HTML/JSON report). It sends no attack payloads;
- a **system** view: everything about this computer (Windows, hardware, memory modules, disks and
  volumes, graphics and displays, network adapters, security state, battery) with live processor,
  memory and storage use, a search across every fact, and copy or export as text or JSON;
- a **processes** view, a better Task Manager: every process with its processor, memory, I/O, GPU and
  network use, live performance charts, and an analysis that points out what stands out (load that
  lasts, memory that keeps growing, programs in temporary folders, programs open to the network);
- an **embedded PowerShell** terminal in tabs, with quick commands;
- **local accounts** that remember what the tools found (history, a device inventory that guesses each
  device's kind — camera, printer, phone, smart speaker, NAS … — the dashboard with a network weather
  report and an activity heatmap);
- a **traffic flows** view of a capture: which devices used which services to reach where, as a Sankey diagram;
- **3D views**: the network map, the scan radar, the traffic view, the signal map and the sign-in globe.

The interface is light: white, warm greys and earthy colours. Java 25 and JavaFX 25, built with
Maven. How it is put together is in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md); how it looks
and reads is in [docs/DESIGN.md](docs/DESIGN.md).

## Screenshots

Rendered by the snapshot tool from the built-in sample data (no real network).

| | |
|---|---|
| ![Dashboard](docs/screenshots/dashboard.png) Dashboard | ![Scanner](docs/screenshots/scanner.png) Scanner, finished scan |
| ![Capture](docs/screenshots/capture.png) Capture, live | ![Topology](docs/screenshots/topology.png) Topology map |
| ![Terminal](docs/screenshots/terminal.png) Terminal | ![Sign in](docs/screenshots/sign-in.png) Sign in |
| ![Nearby networks](docs/screenshots/nearby.png) Nearby networks | ![System](docs/screenshots/system.png) System |
| ![Processes](docs/screenshots/processes.png) Processes | ![Performance](docs/screenshots/performance.png) Processes, performance |
| ![Intrusion detection](docs/screenshots/ids.png) Intrusion detection | ![Traffic flows](docs/screenshots/flows.png) Capture, traffic flows |
| ![Dashboard, weather and heatmap](docs/screenshots/heatmap.png) Dashboard, network weather and activity heatmap | |

## Requirements

- **Windows 10 or 11.** TerraScope runs without administrator rights.
- **JDK 25.** In IntelliJ: *File > Project Structure > SDK > Add SDK > Download JDK*, version 25
  (any vendor). The scripts in `tools/` find a JDK 25 under `%USERPROFILE%\.jdks` (where IntelliJ
  puts downloaded JDKs) or use `JAVA_HOME`.
- **Maven** comes with IntelliJ; the scripts in `tools/` find IntelliJ's copy when `mvn` is not
  on the `PATH`.
- **Npcap** ([npcap.com](https://npcap.com)) for live capture. Without it everything else works,
  including opening `.pcap` files; the Capture screen explains what is missing.
- **Nmap** ([nmap.org](https://nmap.org)), optional. The built-in engine needs nothing. With
  Nmap installed you can choose the Nmap engine on the Scanner screen.

## Run it in IntelliJ

Open the project folder (*File > Open*, pick the folder with `pom.xml`). IntelliJ imports the
Maven project and picks up two shared run configurations from `.run/`:

- **TerraScope**: the real app on your own data.
- **TerraScope (sample data)**: the same app on made-up sample data; nothing is scanned, captured
  or stored. Sign in as `alex` with the password `terrascope-demo`.

Both pass `--enable-native-access=ALL-UNNAMED`, which the database, the capture driver and the
terminal need. If IntelliJ asks for the SDK, choose your JDK 25.

## Run it from a terminal

In PowerShell, from the project folder (`tools\mvn.ps1` finds the JDK and Maven; in Git Bash use
`tools/mvn.sh` with the same arguments):

```powershell
.\tools\mvn.ps1 javafx:run        # start the app (Maven downloads the JavaFX plugin on first use)
.\tools\mvn.ps1 test              # run the tests
.\tools\mvn.ps1 package           # tests, then target\terrascope-0.1.0-all.jar (everything in one jar)

java --enable-native-access=ALL-UNNAMED -jar target\terrascope-0.1.0-all.jar
```

Add `-o` (offline) to the Maven commands once the dependencies are downloaded.

Useful options for `java` (put them before `-jar`):

| Option | Effect |
|---|---|
| `-Dterrascope.demo=true` | sample-data mode (see below) |
| `-Dterrascope.demo.signedIn=true` | with sample data: start signed in as the sample user |
| `-Dterrascope.home=C:\some\folder` | keep the data somewhere else than `%USERPROFILE%\.terrascope` |
| `-Dterrascope.exitAfter=10` | close the window by itself after 10 seconds (scripts, smoke tests) |

JavaFX prints `WARNING: Unsupported JavaFX configuration: classes were loaded from 'unnamed module'`
when started from the class path or the jar. It is harmless.

## Nearby networks

*Nearby networks* (sidebar, after Topology) lists the Wi-Fi networks this computer's Wi-Fi adapter
can hear: name (or "Hidden network"), security (Open, WEP, WPA, WPA2, WPA2/WPA3, WPA3, Enterprise),
signal in % and dBm, band, channel and channel width, the access points of each network and their
makers, the Wi-Fi generation and, when the access point announces it, how many devices use it and
how busy its channel is. A chart shows how crowded each channel of a band is, where your own
network sits and which channel is least crowded; a 3D signal map shows the networks around this
computer by signal strength. Weak protection (open, WEP, WPA/TKIP) comes with plain advice.

It also watches for the sign of an **evil twin**: when the radios heard under one network name do not
agree on protection — one offering an open or weaker connection while another is properly protected.
That is what a rogue access point set up to impersonate a trusted network looks like (and also a
misconfigured extender), so the network is flagged with advice to trust only the protected radio.

**Signal activity (experimental).** In the detail of the network this computer is connected to,
*Watch signal* turns on a coarse motion readout: TerraScope samples the strength of its own link a
few times a second and, from how much that strength jitters, shows **Quiet** or **Movement near the
Wi-Fi** with a small live chart. A person moving through the radio path disturbs the signal, so this
is a rough presence hint on the hardware you already have. It only reads the signal strength Windows
already has for this link — nothing is sent — and it is the only radio sensing an ordinary Wi-Fi card
allows: it cannot tell who or how many, cannot sense a body, and is not for safety or medical use.
(Richer Wi-Fi sensing — breathing, falls, pose — needs the per-subcarrier channel data that only
special ESP32 or research hardware exposes, not a normal laptop adapter.)

**What it does not do.** It is a passive survey. TerraScope reads the list of networks Windows
already keeps from the beacons access points broadcast. It never connects to these networks, never
sends anything addressed to them and never probes devices or ports of a network this computer is
not part of; it does not capture their traffic or try passwords. *Rescan* asks Windows to refresh
its list, the same thing the Wi-Fi menu of Windows does (on some adapters that includes the
standard broadcast "who is there" request every Wi-Fi device sends while looking for networks).
Auto-refresh every 10 seconds is off by default.

It uses the Windows Native Wifi API (`wlanapi.dll`) and falls back to `netsh wlan` when the API is
not available; both work without administrator rights and whatever the language of Windows.
Without a Wi-Fi adapter, with Wi-Fi switched off or with the WLAN service stopped the screen says
so and what to do. Recent Windows 11 versions may hide nearby networks from apps without location
access: allow it in *Settings > Privacy & security > Location* ("Let desktop apps access your
location") and rescan.

## Web check

*Web check* (sidebar, after Nearby networks) is a **passive** web-application review, in the spirit
of OWASP ZAP's passive scanner and spider, for sites **you own or are explicitly authorised to
test**. It has two ways to see a site's traffic:

- an **intercepting proxy** you point your browser at: TerraScope relays what you browse and runs
  its checks on it;
- a **spider** that maps the site by following ordinary links and forms within a scope you set.

It then reports weaknesses with evidence and plain remediation, grouped by risk, and exports an
HTML or JSON report. Passive checks include missing or weak security headers (CSP, HSTS,
X-Content-Type-Options, X-Frame-Options, Referrer-Policy, Permissions-Policy), cookies without
Secure/HttpOnly/SameSite, software-version disclosure, leaked error/stack traces, mixed content,
forms posting over http, password-field autocomplete, sensitive responses that may be cached, CORS
misconfiguration, private-IP or internal-path disclosure, missing or weak TLS and expired or
self-signed certificates, and a missing charset.

**What it does not do.** This tier is passive. It sends **no attack payloads**: it never injects,
fuzzes or tries to exploit anything. The spider follows and fetches ordinary links and forms with
normal requests and **submits nothing crafted**. It does not scan many hosts at once, flood a site
or try to evade anything. Its defaults are polite (a few requests a second, little concurrency, a
page and depth cap, an optional "respect robots.txt", and a Stop that halts within a second).

**Scope lock.** A session has an explicit scope (the origins and URL patterns you include, and any
you exclude). The spider **never** requests a URL outside that scope — this is enforced at the
HTTP-client layer, not just in the UI; off-scope links are listed as "seen" but never fetched. The
proxy relays whatever you browse so browsing works, but it records and checks only what is in scope.
A non-local target (not localhost/`127.0.0.1`/`::1`/`*.localhost`/`*.test`/RFC1918/link-local) asks
for confirmation every time, naming the origin.

**HTTPS interception and the CA.** To review https through the proxy, TerraScope presents a
certificate it signs on the fly from a **local certificate authority**. That CA is generated on this
computer with Bouncy Castle and kept under `%USERPROFILE%\.terrascope\web-ca`; its **private key
never leaves the machine**. For your browser to accept intercepted https you must trust the CA
certificate (`web-ca\ca-cert.pem`) — the screen shows where it is and explains the risk: while the
browser trusts it, TerraScope (and anything that could read that key) can read the https traffic you
send through the proxy. Trust it only on a machine you control, and remove it when you are done.

**Data stays local.** Nothing leaves this computer except the ordinary requests your browsing or the
spider makes to in-scope targets. Obvious secrets — Authorization and Cookie/Set-Cookie headers, and
password-like form fields — are redacted in stored evidence and in reports by default.

## System

*System* (sidebar, after Web check) shows everything TerraScope can read about this computer:

- **Operating system**: edition, version and build, install date, last start and uptime, language,
  time zone;
- **Computer**: name, maker and model, laptop or desktop, workgroup or domain, signed-in user,
  firmware (UEFI or legacy), motherboard and BIOS;
- **Processor**: model, cores and threads, base speed, caches, virtualization;
- **Memory**: installed, usable, in use and committed, and every module with its size, type, speed
  and part number;
- **Storage**: each disk (SSD or HDD, NVMe/SATA/USB, size, health) and each volume (file system, used
  and free);
- **Graphics**: each graphics adapter (video memory, resolution and refresh rate, driver) and display;
- **Network adapters**: status, link speed, MAC, IPv4 and IPv6 addresses, gateway, DNS, DHCP;
- **Security**: antivirus and whether it is up to date, real-time protection, firewall profiles, User
  Account Control, Secure Boot;
- **Battery & power**: charge, status, time left, chemistry, power plan;
- **TerraScope & Java**: versions, data folder, memory TerraScope uses.

Live cards show processor load, memory in use and how full each drive is (refreshed every 2 seconds
while the screen is open). A search box finds any fact across every section ("serial", "MAC",
"driver", a model number). *Copy report* puts the whole report on the clipboard as text; *Export…*
saves it as a `.txt` or `.json` file where you choose. Right-click a value to copy just that value.

**Identifiers stay hidden until you ask.** Serial numbers, the system UUID, the Windows product ID
and the registered owner single out this computer, so they show as `••••••••` and copies and
exports write them as "(hidden)" until you switch on *Show serial numbers and IDs*.

**How it reads.** TerraScope runs one read-only Windows PowerShell script made only of `Get-*`
queries (Windows Management Instrumentation and a few registry values), plus what the Java runtime
knows. It needs no administrator rights, sends nothing on the network and stores nothing. A report
takes a few seconds; if Windows Management Instrumentation does not answer within 30 seconds the
screen says so and shows what Java can tell instead (name, Windows version, processors, memory,
drives, network interfaces).

## Processes

*Processes* (sidebar, after System) is a Task Manager that also explains what it sees. It reads
Windows directly, the same counters Task Manager uses, about once a second while the screen is open.

**Processes tab.** Every process with its CPU share, memory (private working set, as Task Manager
shows it), I/O per second, GPU, network connections and open ports, threads, handles and user,
sorted by any column. Search by name, path, user or PID; *Group by program* folds all copies of one
program (a browser's 20 processes) into one row. Select a process for its details: start time,
processor time, working set and committed memory, parent, the program file with its company,
product and version, a **signature check** (Authenticode: signed by whom, not signed, or tampered),
*Show in Explorer*, and every network connection and listening port it has.

**Analysis.** A card above the list says what stands out, with a *Show* link to the process:

| Finding | When |
|---|---|
| The processor is nearly full | over 90 % for 15 seconds, with the busiest programs |
| A program uses a large share of the processor | 25 % or more for 15 seconds (or one core fully busy) |
| Memory is nearly full / Windows has promised nearly all the memory it can | memory over 85 %, commit over 90 % |
| A program keeps using more memory (possible leak) | its private memory rose steadily by 100 MB and 20 % or more over at least 2 minutes |
| A program holds an unusual number of handles | 10 000 or more |
| A program runs from a temporary, download, public or Recycle Bin folder | always (check its signature) |
| A program accepts connections from other computers | it listens on every network and is not part of Windows |
| The disks are busy nearly all the time / a program reads and writes a lot | over 90 % active / 50 MB/s, for 15 seconds |
| Many copies of one program run | 40 or more |

Load findings need 15 seconds and growth 2 minutes of watching, so a short burst never raises one.

**Performance tab.** The last 60 seconds of the processor (and each logical processor), memory
(in use, cache, committed), disk (read, write, active time), network (received, sent) and GPU
(the busiest engine), with hover read-outs.

**Ending a process.** *End process* asks first, then ends the process at once (unsaved work in it
is lost). TerraScope refuses to end Windows' own critical processes (System, csrss, wininit,
winlogon, services, lsass, dwm and similar) and itself, and checks the start time so a process id
Windows has reused is never ended by mistake. Processes of other users or of Windows need TerraScope
to run as administrator. *Pause* stops updating so the numbers hold still. Nothing on this screen is
stored or sent anywhere.

## Sample-data mode

With `-Dterrascope.demo=true` (or the "TerraScope (sample data)" run configuration) every screen
runs on in-memory sample services: a believable home network, a dozen Wi-Fi networks nearby, scan
history, captures with real decoded packets and a scripted stand-in for the terminal (no PowerShell is started). Nothing is
sent on the network and nothing is stored, except files you export or save yourself. It is meant
for looking around and for screenshots. The title bar says "sample data".

## Portable version (USB stick)

`tools\portable.ps1` builds a TerraScope that runs from a USB stick on any Windows 10 or 11 PC,
with nothing to install:

```powershell
.\tools\portable.ps1              # tests, then the portable build
.\tools\portable.ps1 -SkipTests   # without running the tests first
```

It writes `target\portable\TerraScope\` (about 100 MB: `TerraScope.exe`, the app and a trimmed Java
25 runtime made with `jlink`/`jpackage`) and the same folder as
`target\TerraScope-<version>-portable-win64.zip`. Copy the `TerraScope` folder onto the stick (or
unzip the .zip there) and double-click `TerraScope.exe`; Windows does not start programs from a
stick by itself.

Everything it keeps (accounts, history, devices, settings, exports, logs, temporary files and the
libraries JavaFX unpacks) goes to a `data` folder next to `TerraScope.exe`, so your accounts travel
with the stick and nothing is written to the PC. Live capture still needs Npcap installed on that PC,
and the Nmap engine needs Nmap; everything else works anywhere. The build needs JDK 25 (with
`jpackage`); the icon is drawn from the brand mark by `com.terrascope.dev.IconFile`. TerraScope is
not code-signed, so Windows SmartScreen or Smart App Control may ask before the first start
("More info" > "Run anyway"). The `README.txt` in the folder says the same for whoever uses the stick.

## Intrusion detection

*Intrusion detection* (sidebar, after Capture) is a home IDS. It watches an adapter (or inspects a
saved `.pcap`/`.pcapng` file) and raises alerts from two sources:

- **Rules** in Suricata's format: TerraScope's own 25 (below) and any rule files you import, such as
  the free [Emerging Threats Open](https://rules.emergingthreats.net) set (`emerging-all.rules` for
  Suricata, in the "open" folder). TerraScope runs a real subset of the language: alert rules for
  ip, tcp, udp, icmp, http, dns and tls; addresses and ports with `$HOME_NET`-style variables, lists,
  ranges and negation; `content` with nocase, offset, depth, distance, within, startswith, endswith
  and fast_pattern; `pcre`; `isdataat`; the HTTP request buffers (uri, host, method, user agent,
  headers, cookie, request line), status code and response body; `dns.query`; `tls.sni`; `flow`,
  `flags`, `dsize`, `urilen`, `itype`, `icode`, `ttl`, `ip_proto`, `flowbits`, `threshold` and
  `detection_filter`. A rule that needs anything else is **skipped, never half-run**; the Rules page
  lists each skipped rule with the reason. `$HOME_NET` is this computer's networks plus the private
  ranges. Matching uses a multi-pattern (Aho–Corasick) prefilter, so tens of thousands of rules stay fast.
- **Behavioural detectors**, each of which can be switched off: **ARP spoofing** (an address, above
  all the router's, suddenly answering from another device), **rogue DHCP servers**, **port scans and
  sweeps** (a scan from this computer, such as TerraScope's own Scanner, is only information),
  **beaconing** (a device calling the same internet address at a very regular interval, as malware
  checks in) and **DNS tunnelling and spoofing** (very long or random names, answers nobody asked for).

TerraScope's own rules look for weak spots and warning signs rather than specific malware: passwords
sent in plain text (FTP, POP3, IMAP, SMTP, HTTP Basic, web forms over HTTP, Telnet), SNMP's default
"public" community, SMBv1, TLS 1.0, LLMNR, TFTP, Remote Desktop / file sharing / SSH / Telnet / VNC
reached from the internet, a program asking the router to open a port (UPnP), Windows programs and
PowerShell downloads over plain HTTP, dynamic-DNS and "what is my IP" lookups, crypto-mining (Stratum)
and IRC. To check it works, download the EICAR test file over plain HTTP: it is not a virus, and
TerraScope raises "TerraScope test: the EICAR anti-virus test file crossed the network".

Each alert shows severity, the endpoints, how often it was seen, the evidence, the rule (or how the
detector decided) and what to do; repeats between the same hosts are folded into one, counted.
**Passwords, cookies and tokens are masked** in evidence: an alert says that a password crossed the
network, never what it was. *Mute this alert* stops one signature until TerraScope restarts;
*Export…* saves the alerts as JSON or CSV. Alerts last for the session and are not stored.

**What it can see.** TerraScope only listens: it never blocks, changes or sends traffic. On Wi-Fi
or a switched network a computer sees its own traffic plus what every device broadcasts (ARP, DHCP,
name lookups), so the spoofing and rogue-DHCP detectors cover the whole network, while other devices'
private traffic is only visible from a computer on a switch's mirror port. A live session keeps going
when you leave the screen (it stops when you sign out); it captures only the first 1 KB of each packet
and rolls over to a fresh capture every 500 000 packets, so it can run for days. Live watching needs
Npcap; files can be analysed without it. Imported rules and the on/off switches are kept in
`ids\` in the data folder (so they travel with the portable version).

## Network weather, activity heatmap and traffic flows

The **dashboard** opens with the *network weather*: **Calm**, **Unsettled** or **Stormy**, with the reasons.
Stormy means a high-severity intrusion alert in the last day or a serious scan finding this week;
unsettled means medium alerts or findings, or a device that first appeared in the last day.
At the bottom, the *activity heatmap* shows the last 12 weeks hour by hour (darker is busier), so
habits stand out, such as scans every Monday morning or a device that only appears at night. Filter it
to scans, captures, new devices or Wi-Fi, web and terminal use; hover a cell for what happened.

In **Capture**, *Flows* (toolbar, next to *Packets*) draws the capture as a Sankey diagram:
devices on the left, services (HTTPS, DNS, QUIC…) in the middle and destinations on the right, each
band as wide as the bytes that flowed. Destinations are named from the DNS answers in the capture
itself and from your device list, so it reads "desk-pc → TLS → googlevideo.com" rather than addresses.
It follows the display filter and keeps up with a live capture.

## Accounts and what an account records

Accounts live only on this computer, in a SQLite database. Passwords are stored as Argon2id hashes
with a per-user salt; repeated wrong passwords lock the account for a while. Every user sees only
their own data.

What an account records, and the switch for each (*Account & Settings > Privacy & recording*):

| Recorded | Default |
|---|---|
| Scans: targets, devices found, open ports, services and findings | on |
| Device inventory: one entry per device seen (address, MAC, vendor, name, open ports, first and last seen) | on |
| Capture summaries: counts, protocol mix, top talkers and duration of each capture | on |
| Nearby Wi-Fi networks: name, access point address, signal, channel and security of the networks heard, at most one survey per minute | on |
| Web reviews: the web targets you reviewed, the findings, and redacted request/response evidence (nothing leaves this computer) | on |
| Tool usage: which tool you used, when and for how long; terminal sessions with their number of commands | on |
| Terminal commands: the text of the commands you run | **off**, because commands can contain passwords |

**Packet contents are never recorded.** A capture is kept only when you save it as a file, in the
place you choose. Recorded commands are read from what PowerShell shows on its prompt line, never
from your keystrokes, so what you type at a password prompt that hides it (`Read-Host
-AsSecureString`, `ssh`) is not recorded, even with terminal commands switched on.

Under *Account & Settings > Your data* you can export everything recorded for your account as one
JSON file (it never contains your password hash), delete everything recorded, or delete the
account.

## Responsible use

- Use TerraScope only on networks you own or are authorised to test. Scanning or capturing on
  someone else's network can be against the law and can disturb the devices on it. Each account
  confirms this once, after its first sign-in, before it can scan or capture.
- A scan of any address on the public internet asks for confirmation every time, naming the
  address.
- TerraScope only observes. It connects to ports, reads banners and certificates and does
  protocol handshakes; it never tries to log in, never runs exploits and never floods a device.
  Its defaults are polite (limited speed and concurrency, a cap on the number of addresses per
  scan). User-supplied Nmap options go through an allow-list; options that write files, read
  target lists or load scripts from paths are refused.
- The Wi-Fi survey only listens. It does not connect to, send to or probe the networks it lists.
- The web check is passive and scope-locked: review only sites you own or are explicitly authorised
  to test, it sends no attack payloads, the spider submits nothing crafted, and it never requests a
  URL outside the scope you set. A non-local target is confirmed every time, by name.

## Where the data is

`%USERPROFILE%\.terrascope` (change it with `-Dterrascope.home=<folder>`):

| Path | Contents |
|---|---|
| `terrascope.db` | accounts, settings and everything the accounts recorded |
| `captures\` | working files of running captures; deleted when a capture is closed and at the next start |
| `native\` | the terminal's native helpers, unpacked on first use |
| `ids\` | imported intrusion-detection rules and which rule sets and detectors are on |
| `web-ca\` | the local web-review certificate authority (`ca-cert.pem` and its private key); remove it to untrust it |

Exports and saved capture files go where you choose. To start from scratch, close TerraScope and
delete the folder.

## Project layout

```
pom.xml                    Maven build (single module, Java 25, JavaFX 25.0.4)
.run/                      IntelliJ run configurations
tools/                     mvn.ps1 / mvn.sh (find JDK 25 and Maven), snap.ps1 / snap.sh (screenshots),
                           portable.ps1 (the USB-stick build) and the README.txt it ships
docs/ARCHITECTURE.md       modules, runtime and safety rules, technology decisions
docs/DESIGN.md             visual design, screens, microcopy, accessibility
docs/screenshots/          the pictures in this file
src/main/java/com/terrascope/
  Launcher, App, Wiring    entry point, window, how the services are put together
  core, model, service     event bus and paths, shared records, service interfaces
  data, auth, insights     database, accounts, recorder, history, inventory, dashboard numbers
  scan                     built-in and Nmap engines, target and port specs, probes, findings
  wifi                     passive Wi-Fi survey (Native Wifi API, netsh fallback)
  capture                  Npcap capture, protocol dissectors, display filter, statistics, pcap files
  web                      passive web review (intercepting proxy, scope-locked spider, local CA)
  system                   facts about this computer (read-only CIM through PowerShell, the JVM)
  processes                processes and performance (native Windows calls), analysis
  ids                      intrusion detection: packet decoder, Suricata-rule engine, detectors
  terminal                 embedded PowerShell (JediTerm + ConPTY)
  fx3d                     3D scenes
  ui                       the screens (auth, dashboard, scan, capture, topology, nearby, web,
                           ids, system, processes, terminal, history, account), the shell and the shared UI kit
  demo, dev                sample-data services; snapshot tool
src/main/resources/        theme, screen stylesheets, database migrations
src/test/java/             tests, mirroring the packages; integration/ runs the real app without UI
```

## Testing

```powershell
.\tools\mvn.ps1 -o -q test                        # about 1,700 tests, about 3 minutes
.\tools\mvn.ps1 -o -q test "-Dtest=ProductionFlowTest"
.\tools\mvn.ps1 -o -q test "-Dterrascope.it=true" # also the slow tests that show windows or run Nmap
```

The tests never touch other machines: the engines are tested against servers the tests start on
`127.0.0.1`, live capture only on the Npcap loopback adapter, and recorded files. Tests that need
Npcap skip themselves when it is missing. `integration.ProductionFlowTest` runs the real app
without its window: it creates an account, scans 127.0.0.1 twice and compares the scans, captures
its own traffic on loopback, signs out, exports and checks that nothing is left behind.

### The snapshot tool

`tools\snap.ps1` (or `tools/snap.sh`) renders screens to PNG files on sample data without opening a
window:

```powershell
.\tools\snap.ps1 list                    # every registered shot
.\tools\snap.ps1 dashboard-populated     # one shot  -> .snapshots\dashboard-populated@1x.png
.\tools\snap.ps1 scanner 2               # every shot whose name starts with "scanner", at scale 2
.\tools\snap.ps1 all
```

Shots are registered in each screen package's `ScreenShots` class.

## Troubleshooting

**"Packet capture needs Npcap" / "Npcap is not installed".** Install Npcap from npcap.com and
restart TerraScope. If Npcap was installed with "Restrict Npcap driver's access to Administrators
only", either run TerraScope as administrator or reinstall Npcap without that option.

**The scan finds only a few of my devices.** If a mesh Wi-Fi system (TP-Link Deco, Netgear Orbi,
eero, …) or a second router runs in *router* mode, it builds a separate network behind your main
router, and the devices joined to it cannot be reached from a computer on the main router, not by
TerraScope or anything else. The scan marks such a device "May be running its own network". Switch
the mesh system to access point (bridge) mode in its app, or join its Wi-Fi and scan the network it
gives you. Scanning its addresses (say `192.168.68.0/24`) from the main router's network finds
nothing, and TerraScope says why.

When this computer is joined to such a mesh system, the Scanner notices that its router sits behind
another one (a short trace towards the internet, looking for private routers after the first) and
offers **Scan both**: your own network and the one above it, in one scan. Devices on the network
above answer through your router, so they show without MAC addresses and vendors.

**"Nmap is not installed" / "Nmap was not found".** Install Nmap from nmap.org, or enter the path
of `nmap.exe` in *Account & Settings > Engines*. TerraScope looks in the Program Files folders and
on the `PATH`. The built-in engine works without Nmap.

**Nmap: "needs raw network access" (OS detection, `-sS`, `-sU`, `--traceroute`).** These need
administrator rights. Switch OS detection off and leave those options out: the connect scan works
without special rights. Or start TerraScope as administrator.

**The app does not start: `UnsatisfiedLinkError ... An Application Control policy has blocked
this file`.** JavaFX unpacks its DLLs into `%USERPROFILE%\.openjfx\cache` on first start. Windows
Smart App Control or an organisation's App Control policy can refuse to load DLLs from there.
Ask whoever manages the policy to allow those files, or point JavaFX at a folder the policy
allows with `-Djavafx.cachedir=<folder>`.

**IntelliJ: "invalid source release: 25" or the run configuration has no SDK.** Set the project
SDK to a JDK 25 (*File > Project Structure*).

**Warnings about native access.** Start with `--enable-native-access=ALL-UNNAMED` as above; the
run configurations and the jar's manifest already do.
