package com.terrascope.ui.kit;

import java.util.Locale;

/** The semantic roles of DESIGN §B3; each has an icon, and the word is the caller's. */
public enum Tone {
    INFO(Icon.INFO),
    SUCCESS(Icon.CHECK_CIRCLE),
    WARNING(Icon.ALERT_TRIANGLE),
    DANGER(Icon.ALERT_CIRCLE);

    private final Icon icon;

    Tone(Icon icon) {
        this.icon = icon;
    }

    public Icon icon() {
        return icon;
    }

    /** {@code ts-tone-info} and so on. */
    public String styleClass() {
        return "ts-tone-" + name().toLowerCase(Locale.ROOT);
    }
}
