package com.terrascope.wifi;

import com.terrascope.model.wifi.WifiAccessPoint;

/**
 * One radio as an engine read it, before radios are grouped into networks. The access point's
 * vendor and connected flag are filled in by {@link SurveyAssembler}.
 *
 * @param ssid   empty when hidden
 * @param hidden true when the beacons leave the name out
 */
record Heard(String ssid, boolean hidden, WifiAccessPoint accessPoint) {

    Heard {
        ssid = ssid == null ? "" : ssid;
        hidden = hidden || ssid.isEmpty();
    }
}
