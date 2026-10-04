package com.terrascope.model.wifi;

/**
 * A Wi-Fi adapter of this computer.
 *
 * @param id            stable identity (the Windows interface GUID)
 * @param name          what Windows calls it, e.g. "Wi-Fi" or the adapter's description
 * @param description   the hardware, e.g. "Qualcomm QCA9377 802.11ac Wireless Adapter"
 * @param radioOn       false when the radio is switched off (flight mode, Wi-Fi off)
 * @param connected     true when connected to a network
 * @param connectedSsid the name of that network; empty when not connected or unknown
 */
public record WifiAdapter(String id, String name, String description, boolean radioOn, boolean connected,
                          String connectedSsid) {

    public WifiAdapter {
        id = id == null ? "" : id;
        name = name == null ? "" : name;
        description = description == null ? "" : description;
        connectedSsid = connectedSsid == null ? "" : connectedSsid;
    }

    /** "Connected to Home-5G", "Not connected", "Radio off". */
    public String stateText() {
        if (!radioOn) {
            return "Radio off";
        }
        if (connected) {
            return connectedSsid.isEmpty() ? "Connected" : "Connected to " + connectedSsid;
        }
        return "Not connected";
    }
}
