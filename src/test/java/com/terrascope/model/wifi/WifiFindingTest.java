package com.terrascope.model.wifi;

import com.terrascope.model.scan.Severity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WifiFindingTest {

    private static WifiAccessPoint ap(String bssid, String vendor, WifiSecurity security) {
        return new WifiAccessPoint(bssid, vendor, 70, -55, WifiBand.GHZ_5, 36, 5180, 80, "802.11ax", security,
                false, -1, -1, false);
    }

    private static WifiNetwork net(WifiSecurity weakest, WifiAccessPoint... radios) {
        return new WifiNetwork("COSMOTE-465994", false, weakest, List.of(radios));
    }

    @Test
    void anOpenRadioUnderAProtectedNameLooksLikeAnEvilTwin() {
        WifiNetwork mixed = net(WifiSecurity.OPEN,
                ap("c4:0f:a6:14:25:e4", "AVM", WifiSecurity.WPA2),
                ap("de:ad:be:ef:00:01", "Espressif", WifiSecurity.OPEN));
        List<WifiFinding> findings = WifiFinding.impersonationFindings(mixed);
        assertEquals(1, findings.size());
        assertEquals(Severity.HIGH, findings.getFirst().severity());
        assertTrue(findings.getFirst().detail().contains("different makers"), "names the makers when they differ");
    }

    @Test
    void aWpaRadioBesideWpa2IsAWeakerMediumSignal() {
        WifiNetwork mixed = net(WifiSecurity.WPA,
                ap("c4:0f:a6:14:25:e4", "AVM", WifiSecurity.WPA2),
                ap("c4:0f:a6:14:25:e5", "AVM", WifiSecurity.WPA));
        List<WifiFinding> findings = WifiFinding.impersonationFindings(mixed);
        assertEquals(Severity.MEDIUM, findings.getFirst().severity());
    }

    @Test
    void radiosThatAgreeRaiseNothing() {
        WifiNetwork consistent = net(WifiSecurity.WPA2,
                ap("c4:0f:a6:14:25:e4", "AVM", WifiSecurity.WPA2),
                ap("c4:0f:a6:14:25:e5", "AVM", WifiSecurity.WPA2_WPA3));
        assertTrue(WifiFinding.impersonationFindings(consistent).isEmpty(), "WPA2 and WPA2/WPA3 are both current");
        assertTrue(WifiFinding.impersonationFindings(net(WifiSecurity.WPA2,
                ap("c4:0f:a6:14:25:e4", "AVM", WifiSecurity.WPA2))).isEmpty(), "a single radio cannot disagree");
    }

    @Test
    void theImpersonationFindingIsIncludedInOf() {
        WifiNetwork mixed = net(WifiSecurity.OPEN,
                ap("c4:0f:a6:14:25:e4", "AVM", WifiSecurity.WPA2),
                ap("de:ad:be:ef:00:01", "AVM", WifiSecurity.OPEN));
        assertTrue(WifiFinding.of(mixed).stream().anyMatch(f -> f.title().equals("Radios disagree on protection")));
    }
}
