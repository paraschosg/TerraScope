package com.terrascope.demo;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Hardware vendors by MAC prefix: the vendors of the sample network and the ones most often met
 * at home. Randomised (locally administered) addresses have no vendor. Immutable, thread-safe.
 */
final class VendorCatalog {

    private static final String PREFIXES = """
            DC:39:6F=AVM Audiovisuelles Marketing und Computersysteme GmbH
            3C:A6:2F=AVM Audiovisuelles Marketing und Computersysteme GmbH
            78:8A:20=Ubiquiti Networks Inc.
            FC:EC:DA=Ubiquiti Networks Inc.
            00:11:32=Synology Incorporated
            8C:79:F5=Samsung Electronics Co.,Ltd
            5C:49:7D=Samsung Electronics Co.,Ltd
            BC:60:A7=Sony Interactive Entertainment Inc.
            00:D9:D1=Sony Interactive Entertainment Inc.
            00:80:77=Brother Industries, Ltd.
            AC:18:26=Seiko Epson Corporation
            A4:34:D9=Intel Corporate
            3C:A9:F4=Intel Corporate
            F0:18:98=Apple, Inc.
            F4:5C:89=Apple, Inc.
            3C:22:FB=Apple, Inc.
            A4:83:E7=Apple, Inc.
            D4:BE:D9=Dell Inc.
            F8:BC:12=Dell Inc.
            44:19:B6=Hangzhou Hikvision Digital Technology Co.,Ltd.
            C0:56:E3=Hangzhou Hikvision Digital Technology Co.,Ltd.
            EC:71:DB=Reolink Innovation Limited
            3C:EF:8C=Zhejiang Dahua Technology Co., Ltd.
            50:C7:BF=TP-Link Technologies Co.,Ltd.
            98:DA:C4=TP-Link Technologies Co.,Ltd.
            84:F3:EB=Espressif Inc.
            30:AE:A4=Espressif Inc.
            24:6F:28=Espressif Inc.
            A4:CF:12=Espressif Inc.
            DC:A6:32=Raspberry Pi Trading Ltd
            B8:27:EB=Raspberry Pi Foundation
            E4:5F:01=Raspberry Pi Trading Ltd
            00:17:88=Philips Lighting BV
            94:9F:3E=Sonos, Inc.
            5C:AA:FD=Sonos, Inc.
            FC:65:DE=Amazon Technologies Inc.
            44:65:0D=Amazon Technologies Inc.
            F4:F5:D8=Google, Inc.
            54:60:09=Google, Inc.
            78:11:DC=Xiaomi Communications Co Ltd
            54:E1:AD=LCFC(HeFei) Electronics Technology co., ltd
            98:FA:9B=LCFC(HeFei) Electronics Technology co., ltd
            98:B6:E9=Nintendo Co.,Ltd
            7C:BB:8A=Nintendo Co.,Ltd
            28:18:78=Microsoft Corporation
            00:15:5D=Microsoft Corporation
            04:D4:C4=ASUSTek COMPUTER INC.
            A0:40:A0=NETGEAR
            00:E0:4C=REALTEK SEMICONDUCTOR CORP.
            B0:A7:37=Roku, Inc.
            A8:23:FE=LG Electronics
            00:90:A9=Western Digital
            24:5E:BE=QNAP Systems, Inc.
            """;

    private static final Map<String, String> VENDORS = parse();

    private VendorCatalog() {
    }

    /** Vendor of the address's prefix; empty for unknown prefixes, randomised addresses and bad input. */
    static Optional<String> vendorOf(String mac) {
        String canonical = Mac.canonical(mac == null ? null : mac.trim());
        if (canonical == null || Mac.locallyAdministered(canonical)) {
            return Optional.empty();
        }
        return Optional.ofNullable(VENDORS.get(canonical.substring(0, 8)));
    }

    private static Map<String, String> parse() {
        Map<String, String> vendors = new HashMap<>();
        for (String line : PREFIXES.strip().split("\\R")) {
            int equals = line.indexOf('=');
            vendors.put(line.substring(0, equals).trim().toUpperCase(Locale.ROOT), line.substring(equals + 1).trim());
        }
        return Map.copyOf(vendors);
    }
}
