package com.terrascope.ui.nearby;

import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiNetwork;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * How crowded each channel of a band is, from the radios heard. Each radio counts with a weight
 * for its signal (a radio at -50 dBm or stronger counts 1, one at -90 dBm counts 0.2) on every
 * channel it overlaps: on 2.4 GHz a 20 MHz channel spills over its neighbours (channels five
 * apart do not overlap), on 5 and 6 GHz a radio occupies the 20 MHz channels of its bonded block
 * (40, 80 or 160 MHz). Pure and thread-safe.
 */
final class ChannelCongestion {

    /** The channels that do not overlap on 2.4 GHz; the only ones worth recommending there. */
    static final List<Integer> CLEAR_24 = List.of(1, 6, 11);
    static final List<Integer> CHANNELS_24 = IntStream.rangeClosed(1, 13).boxed().toList();
    static final List<Integer> CHANNELS_5 = List.of(36, 40, 44, 48, 52, 56, 60, 64, 100, 104, 108, 112, 116, 120,
            124, 128, 132, 136, 140, 144, 149, 153, 157, 161, 165);
    /** 5 GHz channels without radar detection (DFS): preferred when as quiet as the others. */
    static final Set<Integer> NO_RADAR_5 = Set.of(36, 40, 44, 48, 149, 153, 157, 161, 165);
    static final List<Integer> CHANNELS_6 = IntStream.iterate(1, c -> c <= 233, c -> c + 4).boxed().toList();

    /**
     * One channel's load.
     *
     * @param score    the weighted sum of radios overlapping it
     * @param networks networks with a radio whose own channel is this one
     * @param own      a radio of the connected network uses it
     */
    record Channel(int number, double score, int networks, boolean own) {
    }

    /**
     * A band's picture.
     *
     * @param channels    every channel of the band that can be recommended or carries a radio,
     *                    ascending
     * @param quietest    the least crowded recommendable channel
     * @param ownChannels channels of the connected network on this band
     * @param sharing     other networks overlapping the connected network's (busiest) channel
     */
    record Picture(WifiBand band, List<Channel> channels, int quietest, List<Integer> ownChannels, int sharing,
                   int radios) {

        double maxScore() {
            return channels.stream().mapToDouble(Channel::score).max().orElse(0);
        }

        Optional<Channel> channel(int number) {
            return channels.stream().filter(c -> c.number() == number).findFirst();
        }
    }

    private ChannelCongestion() {
    }

    /** The weight of a radio by its signal: 1 at -50 dBm or stronger, 0.2 at -90 dBm or weaker. */
    static double weight(int dbm) {
        return Math.clamp((dbm + 100) / 50.0, 0.2, 1.0);
    }

    /** How much a 2.4 GHz radio on {@code channel} disturbs {@code other}: 1 on it, 0 five channels apart. */
    static double overlap24(int channel, int width, int other) {
        int spread = width >= 40 ? 2 : 0;
        int distance = Math.max(0, Math.abs(channel - other) - spread);
        return Math.max(0, 1 - distance / 5.0);
    }

    /** The 20 MHz channels a 5 or 6 GHz radio occupies with its width. */
    static List<Integer> block(WifiBand band, int primary, int width) {
        int span = Math.max(1, Math.max(20, width) / 20);
        if (band == WifiBand.GHZ_6) {
            int index = (primary - 1) / 4;
            int start = index / span * span;
            return IntStream.range(start, start + span).map(i -> 1 + 4 * i).boxed().toList();
        }
        // 5 GHz: blocks aligned on 36, 100 and 149 (channels in steps of 4)
        int base = primary >= 149 ? 149 : primary >= 100 ? 100 : 36;
        int index = (primary - base) / 4;
        int start = index / span * span;
        return IntStream.range(start, start + span).map(i -> base + 4 * i).filter(CHANNELS_5::contains)
                .boxed().toList();
    }

    /** The picture of one band from the networks heard now. */
    static Picture of(WifiBand band, List<WifiNetwork> networks) {
        List<Integer> recommendable = switch (band) {
            case GHZ_2_4 -> CLEAR_24;
            case GHZ_5 -> CHANNELS_5;
            case GHZ_6 -> CHANNELS_6;
        };
        Set<Integer> shown = new LinkedHashSet<>(band == WifiBand.GHZ_2_4 ? CHANNELS_24 : recommendable);
        List<WifiAccessPoint> radios = new ArrayList<>();
        List<Integer> own = new ArrayList<>();
        for (WifiNetwork network : networks) {
            for (WifiAccessPoint ap : network.accessPoints()) {
                if (ap.band() == band && ap.channel() > 0) {
                    radios.add(ap);
                    shown.add(ap.channel());
                    if (network.connected() && !own.contains(ap.channel())) {
                        own.add(ap.channel());
                    }
                }
            }
        }
        List<Channel> channels = new ArrayList<>();
        for (int number : shown.stream().sorted().toList()) {
            double score = 0;
            for (WifiAccessPoint ap : radios) {
                score += weight(ap.signalDbm()) * occupancy(band, ap, number);
            }
            int count = (int) networks.stream().filter(n -> n.accessPoints().stream()
                    .anyMatch(ap -> ap.band() == band && ap.channel() == number)).count();
            channels.add(new Channel(number, score, count, own.contains(number)));
        }
        int quietest = channels.stream().filter(c -> recommendable.contains(c.number()))
                .min(Comparator.comparingDouble(Channel::score)
                        .thenComparing(c -> band == WifiBand.GHZ_5 && !NO_RADAR_5.contains(c.number()))
                        .thenComparingInt(Channel::number))
                .map(Channel::number).orElse(recommendable.getFirst());
        int sharing = 0;
        if (!own.isEmpty()) {
            int busiest = own.stream().max(Comparator.comparingDouble(ch -> channels.stream()
                    .filter(c -> c.number() == ch).findFirst().map(Channel::score).orElse(0.0))).orElseThrow();
            sharing = (int) networks.stream().filter(n -> !n.connected()).filter(n -> n.accessPoints().stream()
                    .anyMatch(ap -> ap.band() == band && occupancy(band, ap, busiest) >= 0.5)).count();
        }
        return new Picture(band, List.copyOf(channels), quietest, List.copyOf(own), sharing, radios.size());
    }

    /** How much of channel {@code number} a radio occupies, 0..1. */
    static double occupancy(WifiBand band, WifiAccessPoint ap, int number) {
        if (band == WifiBand.GHZ_2_4) {
            return overlap24(ap.channel(), ap.channelWidthMhz(), number);
        }
        return block(band, ap.channel(), ap.channelWidthMhz()).contains(number) ? 1 : 0;
    }

    /** The sentence under the chart: where your network is and which channel is least crowded. */
    static String recommendation(Picture picture) {
        String band = picture.band().label();
        if (picture.radios() == 0) {
            return "No networks heard on " + band + ".";
        }
        if (picture.ownChannels().isEmpty()) {
            return "Channel " + picture.quietest() + " is the least crowded on " + band + ".";
        }
        int own = picture.ownChannels().getFirst();
        String others = picture.sharing() == 0 ? "with no other network nearby"
                : "shared with " + picture.sharing() + (picture.sharing() == 1 ? " other network" : " other networks");
        if (picture.sharing() == 0) {
            return "Your network is on channel " + own + ", " + others + ".";
        }
        if (picture.ownChannels().contains(picture.quietest())) {
            return "Your network is on channel " + own + ", " + others + ". That is the least crowded channel here.";
        }
        double ownScore = picture.channel(own).map(Channel::score).orElse(0.0);
        double best = picture.channel(picture.quietest()).map(Channel::score).orElse(0.0);
        if (ownScore - best < 0.5) {
            return "Your network is on channel " + own + ", " + others + ". No channel here is clearly quieter.";
        }
        return "Your network is on channel " + own + ", " + others + ". Channel " + picture.quietest()
                + " is less crowded; you can choose it in your router's Wi-Fi settings.";
    }
}
