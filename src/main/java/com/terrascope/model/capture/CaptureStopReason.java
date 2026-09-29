package com.terrascope.model.capture;

public enum CaptureStopReason {
    STOPPED_BY_USER("Stopped"),
    LIMIT_REACHED("Stopped at the packet or time limit"),
    END_OF_FILE("End of file"),
    INTERFACE_LOST("The adapter went away"),
    ERROR("Stopped by an error");

    private final String label;

    CaptureStopReason(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
