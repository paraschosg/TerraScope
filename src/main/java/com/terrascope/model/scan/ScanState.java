package com.terrascope.model.scan;

public enum ScanState {
    RUNNING, COMPLETED, CANCELLED, FAILED;

    public boolean finished() {
        return this != RUNNING;
    }
}
