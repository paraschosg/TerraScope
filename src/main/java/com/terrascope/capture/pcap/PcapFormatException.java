package com.terrascope.capture.pcap;

import java.io.IOException;

/** A file that is not, or no longer, a readable capture file. The message is fit for the user. */
public final class PcapFormatException extends IOException {

    public PcapFormatException(String message) {
        super(message);
    }
}
