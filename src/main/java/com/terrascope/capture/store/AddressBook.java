package com.terrascope.capture.store;

import com.terrascope.capture.dissect.Address;
import com.terrascope.capture.dissect.AddressKind;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Numbers every distinct address of a capture, so that a packet keeps two ints instead of two
 * addresses. One thread adds; any thread reads the ids of packets that are already published.
 */
final class AddressBook {

    private final Map<Address, Integer> ids = new HashMap<>();
    private volatile Address[] addresses = new Address[64];
    private volatile String[] texts = new String[64];
    private int count;

    /** The id of the address, adding it when it is new. Writer thread only. */
    int idOf(AddressKind kind, long high, long low) {
        Address address = new Address(kind, high, low);
        Integer known = ids.get(address);
        if (known != null) {
            return known;
        }
        int id = count;
        Address[] currentAddresses = addresses;
        String[] currentTexts = texts;
        if (id == currentAddresses.length) {
            currentAddresses = Arrays.copyOf(currentAddresses, id * 2);
            currentTexts = Arrays.copyOf(currentTexts, id * 2);
        }
        currentAddresses[id] = address;
        currentTexts[id] = address.text();
        texts = currentTexts;
        addresses = currentAddresses;
        ids.put(address, id);
        count++;
        return id;
    }

    Address address(int id) {
        return addresses[id];
    }

    String text(int id) {
        return id < 0 ? "" : texts[id];
    }

    int size() {
        return count;
    }
}
