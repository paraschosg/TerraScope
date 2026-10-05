package com.terrascope.web;

import com.terrascope.model.web.WebHeader;

import java.net.http.HttpHeaders;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Converts between the JDK HttpClient header shape and the model's {@link WebHeader} list. */
final class HttpWire {

    private HttpWire() {
    }

    static List<WebHeader> toHeaders(HttpHeaders headers) {
        List<WebHeader> out = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : headers.map().entrySet()) {
            if (entry.getKey().startsWith(":")) {
                continue; // pseudo-headers
            }
            for (String value : entry.getValue()) {
                out.add(new WebHeader(entry.getKey(), value));
            }
        }
        return out;
    }
}
