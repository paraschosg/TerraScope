package com.terrascope.web;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A small tolerant HTML reader: enough to find links, resource references and forms for the spider
 * and the passive rules. No new dependency; it never executes anything and never throws on hostile
 * input. It is deliberately forgiving rather than correct for every edge case.
 */
public final class HtmlScan {

    /** A tag attribute's value, e.g. the href of an anchor. */
    private static final Pattern TAG = Pattern.compile("<\\s*([a-zA-Z][a-zA-Z0-9]*)([^>]*)>", Pattern.DOTALL);
    private static final Pattern ATTR =
            Pattern.compile("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^\\s\">]+))");
    private static final Pattern FORM_BLOCK =
            Pattern.compile("<\\s*form\\b([^>]*)>(.*?)<\\s*/\\s*form\\s*>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);

    /** A discovered form, before it is resolved to a {@code model.web.WebForm}. */
    public record RawForm(String method, String action, List<String> fields, boolean hasPassword,
                          boolean passwordAutocompletes) {
    }

    /** A referenced sub-resource and whether it was referenced over plain http. */
    public record Resource(String url, String kind) {
    }

    private final String html;

    public HtmlScan(String html) {
        this.html = html == null ? "" : html;
    }

    /** Absolute link URLs from {@code <a href>} and {@code <area href>}, resolved against {@code base}. */
    public List<URI> links(URI base) {
        Set<URI> out = new LinkedHashSet<>();
        Matcher tag = TAG.matcher(html);
        while (tag.find()) {
            String element = tag.group(1).toLowerCase(Locale.ROOT);
            if (!element.equals("a") && !element.equals("area")) {
                continue;
            }
            String href = attribute(tag.group(2), "href");
            resolve(base, href).ifPresent(out::add);
        }
        return new ArrayList<>(out);
    }

    /** Sub-resources ({@code script src}, {@code img src}, {@code link href}, {@code iframe src}). */
    public List<Resource> resources(URI base) {
        List<Resource> out = new ArrayList<>();
        Matcher tag = TAG.matcher(html);
        while (tag.find()) {
            String element = tag.group(1).toLowerCase(Locale.ROOT);
            String attrs = tag.group(2);
            String url = switch (element) {
                case "script", "img", "iframe", "source", "audio", "video", "embed" -> attribute(attrs, "src");
                case "link" -> attribute(attrs, "href");
                case "object" -> attribute(attrs, "data");
                default -> "";
            };
            if (!url.isBlank()) {
                resolve(base, url).ifPresent(u -> out.add(new Resource(u.toString(), element)));
            }
        }
        return out;
    }

    /** Forms with their method, action (resolved), field names and password details. */
    public List<RawForm> forms(URI base) {
        List<RawForm> out = new ArrayList<>();
        Matcher block = FORM_BLOCK.matcher(html);
        while (block.find()) {
            String formAttrs = block.group(1);
            String body = block.group(2);
            String method = attribute(formAttrs, "method");
            method = method.isBlank() ? "GET" : method.toUpperCase(Locale.ROOT);
            String action = attribute(formAttrs, "action");
            String resolved = resolve(base, action).map(URI::toString).orElse(base.toString());
            List<String> fields = new ArrayList<>();
            boolean hasPassword = false;
            boolean passwordAutocompletes = false;
            Matcher input = TAG.matcher(body);
            while (input.find()) {
                String element = input.group(1).toLowerCase(Locale.ROOT);
                if (!element.equals("input") && !element.equals("textarea") && !element.equals("select")) {
                    continue;
                }
                String attrs = input.group(2);
                String name = attribute(attrs, "name");
                if (!name.isBlank()) {
                    fields.add(name);
                }
                if (element.equals("input") && attribute(attrs, "type").equalsIgnoreCase("password")) {
                    hasPassword = true;
                    String auto = attribute(attrs, "autocomplete").toLowerCase(Locale.ROOT);
                    if (auto.isBlank() || auto.equals("on")) {
                        passwordAutocompletes = true;
                    }
                }
            }
            out.add(new RawForm(method, resolved, fields, hasPassword, passwordAutocompletes));
        }
        return out;
    }

    /** The value of {@code attr} in a tag's attribute text, or empty. */
    public static String attribute(String attrs, String attr) {
        Matcher m = ATTR.matcher(attrs == null ? "" : attrs);
        while (m.find()) {
            if (m.group(1).equalsIgnoreCase(attr)) {
                String v = m.group(3) != null ? m.group(3) : m.group(4) != null ? m.group(4) : m.group(5);
                return v == null ? "" : v.strip();
            }
        }
        return "";
    }

    private static java.util.Optional<URI> resolve(URI base, String href) {
        if (href == null || href.isBlank()) {
            return java.util.Optional.empty();
        }
        String h = href.strip();
        String lower = h.toLowerCase(Locale.ROOT);
        if (lower.startsWith("javascript:") || lower.startsWith("mailto:") || lower.startsWith("tel:")
                || lower.startsWith("data:") || lower.startsWith("#")) {
            return java.util.Optional.empty();
        }
        try {
            URI resolved = base.resolve(new URI(h));
            if (resolved.getScheme() == null) {
                return java.util.Optional.empty();
            }
            // drop the fragment
            return java.util.Optional.of(new URI(resolved.getScheme(), resolved.getRawSchemeSpecificPart(), null));
        } catch (URISyntaxException | IllegalArgumentException malformed) {
            return java.util.Optional.empty();
        }
    }
}
