package com.terrascope.fx3d.kit;

import com.terrascope.model.capture.ProtocolFamily;
import javafx.scene.paint.Color;

/**
 * Every colour the scenes use: the materials table of docs/DESIGN.md §G, the lights, the backdrop
 * and the label colours. Scenes never write a colour anywhere else.
 */
public final class ScenePalette {

    private ScenePalette() {
    }

    /** Fill of every scene, {@code -ts-n25}. */
    public static final Color BACKDROP = Color.web("#FBFAF8");

    public static final Color LIGHT_AMBIENT = Color.web("#9E9E9E");
    public static final Color LIGHT_KEY = Color.web("#807C75");
    public static final Color LIGHT_FILL = Color.web("#1C1D1F");
    /** The pale globe core has its own, softer pair of lights. */
    public static final Color GLOBE_LIGHT_AMBIENT = Color.web("#DBDBDB");
    public static final Color GLOBE_LIGHT_KEY = Color.web("#292929");

    /** Specular colour of every lit material. */
    public static final Color SPECULAR = Color.web("#595959");
    /** Specular colour of matte and unlit materials, and the diffuse colour of unlit ones. */
    public static final Color NONE = Color.BLACK;

    /** Gateway, group hub, the hub of the radar, the gateway label and the contact shadow. */
    public static final Color GATEWAY = Color.web("#5B4636");
    public static final Color THIS_COMPUTER = Color.web("#36566F");
    public static final Color HOST_ONLINE = Color.web("#7C8456");
    public static final Color HOST_NEW = Color.web("#A04A2C");
    public static final Color HOST_OFFLINE = Color.web("#6A655D");

    /** Halo and ground ring of the selection, hover proxy, ring of a new host, beacon, ripple, progress arc. */
    public static final Color ACCENT_MARK = Color.web("#B85C3A");
    public static final Color HOVER_GLOW = Color.web("#5A2A1A");
    /** Opacity of the selection halo. */
    public static final double HALO_ALPHA = 0.22;
    /** Share of its own brightness a selected node emits. */
    public static final double SELECTED_GLOW = 0.55;
    /** Opacity of the beacon when it leaves the gateway. */
    public static final double BEACON_ALPHA = 0.35;
    /** Opacity of a ripple when it leaves its blip. */
    public static final double RIPPLE_ALPHA = 0.85;

    public static final Color LINK = Color.web("#8C867C");
    public static final Color LINK_ACTIVE = Color.web("#524E47");

    /** Ground rings, spokes and orbit tubes. */
    public static final Color RING = Color.web("#CFC9BE");
    public static final Color RADAR_RIM = Color.web("#8C867C");
    public static final Color RADAR_DISC = Color.web("#F6F4F0");
    public static final Color RADAR_STEM = Color.web("#8C867C");
    public static final Color SWEEP = Color.web("#7C8456");
    public static final double SWEEP_ALPHA = 0.55;

    public static final Color GLOBE_CORE = Color.web("#F6F4F0");
    /** Equator and every ninetieth meridian. */
    public static final Color GLOBE_WIRE_MAJOR = Color.web("#ABA59B");
    public static final Color GLOBE_WIRE = Color.web("#CFC9BE");

    public static final Color SHADOW = Color.web("#5B4636");
    public static final double SHADOW_ALPHA = 0.42;

    public static final Color LABEL_TEXT = Color.web("#211F1B");
    public static final Color LABEL_FILL = Color.web("#FFFFFF");
    public static final Color LABEL_TEXT_ON_FILL = Color.web("#FFFFFF");
    public static final Color LABEL_FILL_GATEWAY = GATEWAY;
    /** Fill of the label of the hovered and of the selected node, {@code -ts-accent}. */
    public static final Color LABEL_FILL_ACCENT = Color.web("#A04A2C");

    /** Hairlines of the 2D view while a Windows contrast theme is active, {@code -ts-n900}. */
    public static final Color CONTRAST_HAIRLINE = Color.web("#211F1B");

    private static final Color WEB = Color.web("#A85A38");
    private static final Color UDP = Color.web("#5C85A3");
    private static final Color LINK_LAYER = Color.web("#35221D");
    private static final Color TCP = Color.web("#243C4C");
    private static final Color CONTROL = Color.web("#1F6B69");
    private static final Color SECURE = Color.web("#414918");
    private static final Color NAMES = Color.web("#AD851F");
    private static final Color OTHER = Color.web("#8C867C");

    /** The colour of a packet pulse; the same colour the charts use for the family. */
    public static Color of(ProtocolFamily family) {
        return switch (family) {
            case WEB -> WEB;
            case UDP -> UDP;
            case LINK -> LINK_LAYER;
            case TCP -> TCP;
            case CONTROL -> CONTROL;
            case SECURE -> SECURE;
            case NAMES -> NAMES;
            case OTHER -> OTHER;
        };
    }

    /** Wi-Fi bands on the signal map: the first, second and fifth categorical colours (DESIGN B5). */
    public static final Color BAND_2_4 = Color.web("#A85A38");
    public static final Color BAND_5 = Color.web("#5C85A3");
    public static final Color BAND_6 = Color.web("#1F6B69");

    /** The colour of a Wi-Fi band; the same colour the channel chart uses. */
    public static Color of(com.terrascope.model.wifi.WifiBand band) {
        return switch (band) {
            case GHZ_2_4 -> BAND_2_4;
            case GHZ_5 -> BAND_5;
            case GHZ_6 -> BAND_6;
        };
    }

    /** The same colour with another opacity. */
    public static Color withAlpha(Color color, double alpha) {
        return Color.color(color.getRed(), color.getGreen(), color.getBlue(), Math.clamp(alpha, 0.0, 1.0));
    }
}
