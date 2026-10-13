TerraScope, portable
====================

Start TerraScope.exe. Nothing needs to be installed and no administrator rights are needed.

Everything TerraScope keeps (accounts, scan history, devices, settings, exports, logs and its
temporary files) is in the "data" folder next to TerraScope.exe, created on first start. Nothing
is written to the computer you run it on, so your accounts and history travel with the stick.
To start from scratch, close TerraScope and delete the data folder.

On any Windows 10 or 11 PC (64-bit):

  * Everything works without installing anything, except live packet capture, which needs Npcap
    installed on that PC (https://npcap.com). Opening and saving .pcap files works without it.
  * The Nmap engine is optional and needs Nmap installed on that PC (https://nmap.org); the
    built-in scanner works everywhere.
  * Ending other users' or Windows' processes, and some Nmap options, need TerraScope to be started
    as administrator (right-click TerraScope.exe > Run as administrator).

Windows does not start programs from USB sticks by itself; double-click TerraScope.exe.

If Windows refuses to start it ("Smart App Control blocked an app" or "Windows protected your PC"):
TerraScope is not code-signed. Choose "More info" > "Run anyway", or ask whoever manages the PC.

Keep the stick in while TerraScope runs; pulling it out closes the database uncleanly. Close
TerraScope first, then use "Safely Remove Hardware".

Use TerraScope only on networks and computers you own or are authorised to test.
