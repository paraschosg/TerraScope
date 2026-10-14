package com.terrascope.ui.kit;

/**
 * Every icon of DESIGN §I, one constant per Feather literal. Create nodes with {@link Icons}.
 * Names follow the literal ({@code fth-share-2} is {@link #SHARE_2}); the comment says the use.
 */
public enum Icon {
    // Navigation
    /** Dashboard. */ GRID("fth-grid"),
    /** Scanner. */ CROSSHAIR("fth-crosshair"),
    /** Capture. */ ACTIVITY("fth-activity"),
    /** Topology. */ SHARE_2("fth-share-2"),
    /** Terminal. */ TERMINAL("fth-terminal"),
    /** History and devices. */ CLOCK("fth-clock"),
    /** Account and settings. */ SETTINGS("fth-settings"),
    /** Collapse the sidebar. */ CHEVRONS_LEFT("fth-chevrons-left"),
    /** Expand the sidebar. */ CHEVRONS_RIGHT("fth-chevrons-right"),
    USER("fth-user"),

    // Actions
    PLAY("fth-play"),
    /** Stop. */ SQUARE("fth-square"),
    REFRESH_CW("fth-refresh-cw"),
    DOWNLOAD("fth-download"),
    FOLDER("fth-folder"),
    SAVE("fth-save"),
    FILTER("fth-filter"),
    COPY("fth-copy"),
    EDIT_2("fth-edit-2"),
    TRASH_2("fth-trash-2"),
    PLUS("fth-plus"),
    /** Close, dismiss. */ X("fth-x"),
    CHECK("fth-check"),
    MORE_HORIZONTAL("fth-more-horizontal"),
    SLIDERS("fth-sliders"),
    /** Insert a command. */ CORNER_DOWN_RIGHT("fth-corner-down-right"),
    LOG_OUT("fth-log-out"),
    SEARCH("fth-search"),

    // Disclosure
    CHEVRON_RIGHT("fth-chevron-right"),
    CHEVRON_DOWN("fth-chevron-down"),
    ARROW_RIGHT("fth-arrow-right"),
    /** Sent. */ ARROW_UP_RIGHT("fth-arrow-up-right"),
    /** Received. */ ARROW_DOWN_LEFT("fth-arrow-down-left"),
    /** Toggle a side panel. */ SIDEBAR("fth-sidebar"),

    // Status
    CHECK_CIRCLE("fth-check-circle"),
    ALERT_TRIANGLE("fth-alert-triangle"),
    ALERT_CIRCLE("fth-alert-circle"),
    INFO("fth-info"),
    LOCK("fth-lock"),
    EYE("fth-eye"),
    EYE_OFF("fth-eye-off"),
    SHIELD("fth-shield"),

    // Devices
    /** Gateway. */ RADIO("fth-radio"),
    MONITOR("fth-monitor"),
    SMARTPHONE("fth-smartphone"),
    PRINTER("fth-printer"),
    SERVER("fth-server"),
    HARD_DRIVE("fth-hard-drive"),
    TV("fth-tv"),
    CPU("fth-cpu"),
    /** The internet. */ GLOBE("fth-globe"),
    /** Unknown device. */ HELP_CIRCLE("fth-help-circle"),

    // Network
    WIFI("fth-wifi"),
    WIFI_OFF("fth-wifi-off"),
    /** Wired connection. */ LINK_2("fth-link-2"),
    /** Loopback. */ REPEAT("fth-repeat"),
    /** Port. */ HASH("fth-hash"),
    /** Packet. */ PACKAGE("fth-package"),
    LAYERS("fth-layers"),
    /** Conversation. */ LINK("fth-link"),

    // Map and data
    /** Show on map. */ MAP_PIN("fth-map-pin"),
    ZOOM_IN("fth-zoom-in"),
    ZOOM_OUT("fth-zoom-out"),
    /** Reset view. */ ROTATE_CCW("fth-rotate-ccw"),
    /** Labels. */ TAG("fth-tag"),
    DATABASE("fth-database"),
    FILE_TEXT("fth-file-text"),

    // Network weather and smart home
    /** Calm. */ SUN("fth-sun"),
    /** Unsettled. */ CLOUD("fth-cloud"),
    /** Stormy. */ CLOUD_LIGHTNING("fth-cloud-lightning"),
    /** Smart home. */ HOME("fth-home"),
    /** Camera. */ VIDEO("fth-video"),
    /** Speaker. */ SPEAKER("fth-speaker"),
    /** Smart plug, light. */ ZAP("fth-zap"),
    /** Streaming device. */ CAST("fth-cast");

    private final String literal;

    Icon(String literal) {
        this.literal = literal;
    }

    /** The Ikonli literal, e.g. {@code fth-grid}; also usable as {@code -fx-icon-code} in CSS. */
    public String literal() {
        return literal;
    }
}
