package com.terrascope.model.wifi;

import java.util.Optional;

/** The frequency bands of Wi-Fi, with the channel numbering of IEEE 802.11. */
public enum WifiBand {
    GHZ_2_4("2.4 GHz", 1, 14),
    GHZ_5("5 GHz", 32, 177),
    GHZ_6("6 GHz", 1, 233);

    private final String label;
    private final int firstChannel;
    private final int lastChannel;

    WifiBand(String label, int firstChannel, int lastChannel) {
        this.label = label;
        this.firstChannel = firstChannel;
        this.lastChannel = lastChannel;
    }

    /** "2.4 GHz", "5 GHz", "6 GHz". */
    public String label() {
        return label;
    }

    /** True when the number is a channel of this band. */
    public boolean hasChannel(int channel) {
        return channel >= firstChannel && channel <= lastChannel;
    }

    /**
     * The band of a channel centre frequency.
     *
     * @param megahertz centre frequency in MHz
     */
    public static Optional<WifiBand> ofFrequency(int megahertz) {
        if (megahertz >= 2400 && megahertz <= 2500) {
            return Optional.of(GHZ_2_4);
        }
        if (megahertz >= 5150 && megahertz <= 5925) {
            return Optional.of(GHZ_5);
        }
        if (megahertz >= 5925 && megahertz <= 7125) {
            return Optional.of(GHZ_6);
        }
        return Optional.empty();
    }

    /** The channel of a centre frequency in this band; 0 when it is not one. */
    public int channelOf(int megahertz) {
        int channel = switch (this) {
            case GHZ_2_4 -> megahertz == 2484 ? 14 : (megahertz - 2407) / 5;
            case GHZ_5 -> (megahertz - 5000) / 5;
            case GHZ_6 -> megahertz == 5935 ? 2 : (megahertz - 5950) / 5;
        };
        return hasChannel(channel) && frequencyOf(channel) == megahertz ? channel : 0;
    }

    /** The centre frequency of a channel of this band, in MHz; 0 when it is not one. */
    public int frequencyOf(int channel) {
        if (!hasChannel(channel)) {
            return 0;
        }
        return switch (this) {
            case GHZ_2_4 -> channel == 14 ? 2484 : 2407 + 5 * channel;
            case GHZ_5 -> 5000 + 5 * channel;
            case GHZ_6 -> channel == 2 ? 5935 : 5950 + 5 * channel;
        };
    }
}
