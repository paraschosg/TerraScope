package com.terrascope.wifi;

import com.terrascope.model.wifi.WifiAdapter;
import com.terrascope.service.WirelessException;

import java.util.List;

/** One way of reading what the Wi-Fi adapter hears: the Native Wifi API or netsh. */
interface WifiEngine {

    /**
     * What was read.
     *
     * @param connectedBssid empty when not connected or unknown
     * @param connectedSsid  empty when not connected or unknown
     */
    record Reading(WifiAdapter adapter, List<Heard> heard, String connectedBssid, String connectedSsid) {

        public Reading {
            heard = List.copyOf(heard);
            connectedBssid = connectedBssid == null ? "" : connectedBssid;
            connectedSsid = connectedSsid == null ? "" : connectedSsid;
        }
    }

    List<WifiAdapter> adapters() throws WirelessException;

    /** @param refresh true = ask the adapter to refresh its list first and wait for it */
    Reading read(boolean refresh) throws WirelessException, InterruptedException;
}
