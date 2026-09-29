package com.terrascope.model;

/**
 * Whether a capability can be used on this computer right now.
 *
 * @param available true when usable
 * @param title     short state, e.g. "Npcap is not installed"; for available capabilities the
 *                  detected version, e.g. "Npcap 1.88"
 * @param reason    one sentence explaining why it is unavailable; empty when available
 * @param advice    one sentence telling the user what to do; empty when available
 */
public record Availability(boolean available, String title, String reason, String advice) {

    public static Availability ready(String title) {
        return new Availability(true, title, "", "");
    }

    public static Availability missing(String title, String reason, String advice) {
        return new Availability(false, title, reason, advice);
    }
}
