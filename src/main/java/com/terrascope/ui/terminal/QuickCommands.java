package com.terrascope.ui.terminal;

import java.util.List;

/**
 * Useful network commands for the quick-commands panel (DESIGN §F6), grouped. They are only ever
 * typed onto the prompt, never submitted: "Nothing runs until you press Enter." Every command reads
 * the network and changes nothing. {@code {address}} is replaced with the address the tab was
 * opened from, else the gateway. Pure, thread-safe.
 */
final class QuickCommands {

    static final String PLACEHOLDER = "{address}";
    static final String FALLBACK_ADDRESS = "127.0.0.1";

    record Entry(String title, String template) {
        /** The command line with the address filled in. */
        String line(String address) {
            return template.replace(PLACEHOLDER, address == null || address.isBlank() ? FALLBACK_ADDRESS : address);
        }
    }

    record Group(String title, List<Entry> entries) {
        Group {
            entries = List.copyOf(entries);
        }
    }

    static final List<Group> GROUPS = List.of(
            new Group("Discover", List.of(
                    new Entry("Show network settings", "Get-NetIPConfiguration"),
                    new Entry("List this computer's addresses", "Get-NetIPAddress -AddressFamily IPv4"),
                    new Entry("Show open connections", "Get-NetTCPConnection -State Established"))),
            new Group("Test a connection", List.of(
                    new Entry("Ping a device", "Test-Connection " + PLACEHOLDER + " -Count 4"),
                    new Entry("Test a port", "Test-NetConnection " + PLACEHOLDER + " -Port 443"),
                    new Entry("Trace the route", "Test-NetConnection " + PLACEHOLDER + " -TraceRoute"))),
            new Group("Name resolution", List.of(
                    new Entry("Look up a name", "Resolve-DnsName " + PLACEHOLDER),
                    new Entry("Show DNS servers", "Get-DnsClientServerAddress -AddressFamily IPv4"),
                    new Entry("Show the DNS cache", "Get-DnsClientCache"))),
            new Group("Routes and neighbours", List.of(
                    new Entry("Show routes", "Get-NetRoute -AddressFamily IPv4"),
                    new Entry("Show the default gateway", "Get-NetRoute -DestinationPrefix 0.0.0.0/0"),
                    new Entry("Show neighbours (ARP table)", "Get-NetNeighbor -AddressFamily IPv4"))));

    private QuickCommands() {
    }
}
