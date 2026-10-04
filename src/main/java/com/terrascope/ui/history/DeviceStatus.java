package com.terrascope.ui.history;

import com.terrascope.model.inventory.Device;
import com.terrascope.model.topology.NodeStatus;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.StateMark;

import java.util.List;

/**
 * How a device's state reads everywhere in TerraScope (History, Topology): shape and word. New
 * (first seen this week and not marked as known) outranks online and offline. Pure, thread-safe.
 */
public final class DeviceStatus {

    public static final String ONLINE = "Online";
    public static final String OFFLINE = "Offline";
    public static final String NEW = "New";

    private DeviceStatus() {
    }

    public static NodeStatus of(Device device) {
        if (device.recent()) {
            return NodeStatus.NEW;
        }
        return device.online() ? NodeStatus.ONLINE : NodeStatus.OFFLINE;
    }

    public static String word(Device device) {
        return word(of(device));
    }

    public static String word(NodeStatus status) {
        return switch (status) {
            case NEW -> NEW;
            case ONLINE -> ONLINE;
            case OFFLINE -> OFFLINE;
            case UNKNOWN -> "Unknown";
        };
    }

    public static StateMark.Kind mark(NodeStatus status) {
        return switch (status) {
            case NEW -> StateMark.Kind.NEW;
            case ONLINE -> StateMark.Kind.ON;
            case OFFLINE, UNKNOWN -> StateMark.Kind.OFF;
        };
    }

    public static StateMark.Kind mark(Device device) {
        return mark(of(device));
    }

    /** "31 devices, 3 new, 4 offline"; the parts that are zero are left out ("1 device"). */
    public static String summary(List<Device> devices) {
        long fresh = devices.stream().filter(Device::recent).count();
        long offline = devices.stream().filter(d -> !d.online()).count();
        StringBuilder text = new StringBuilder(Formats.plural(devices.size(), "device", "devices"));
        if (fresh > 0) {
            text.append(", ").append(Formats.count(fresh)).append(" new");
        }
        if (offline > 0) {
            text.append(", ").append(Formats.count(offline)).append(" offline");
        }
        return text.toString();
    }
}
