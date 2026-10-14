package com.terrascope.model.inventory;

/**
 * A guess at what kind of device this is, worked out from what scans already saw — its MAC
 * vendor, its name, the ports it had open and the OS guess. Nothing extra is asked of the device.
 * A guess only: {@link #UNKNOWN} when the signs are too thin.
 */
public enum DeviceType {

    ROUTER("Router or access point"),
    COMPUTER("Computer"),
    PHONE("Phone or tablet"),
    PRINTER("Printer"),
    CAMERA("Camera"),
    TV("TV or streaming box"),
    SPEAKER("Smart speaker"),
    NAS("Network storage"),
    IOT("Smart-home device"),
    SERVER("Server"),
    GAME_CONSOLE("Game console"),
    UNKNOWN("Unknown");

    private final String label;

    DeviceType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean known() {
        return this != UNKNOWN;
    }
}
