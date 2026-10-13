package com.terrascope.ui.system;

/** The words of the System screen. */
final class SystemWords {

    static final String READ_ONLY = "Read from this computer only. TerraScope sends none of this anywhere and "
            + "does not store it; Copy and Export are the only ways it leaves this screen.";
    static final String READING = "Reading this computer's details (a few seconds)";
    static final String IDENTIFIERS_TIP = "Serial numbers, the system UUID, the Windows product ID and the "
            + "registered owner single out this computer. They are hidden on screen, in copies and in exports "
            + "until you switch this on.";
    static final String HIDDEN_TIP = "Hidden. Switch on \"Show serial numbers and IDs\" in the toolbar to see it.";

    private SystemWords() {
    }

    /**
     * "11th Gen Intel(R) Core(TM) i7-1165G7 @ 2.80GHz" → "Intel Core i7-1165G7";
     * "AMD Ryzen 7 5800X 8-Core Processor" → "AMD Ryzen 7 5800X".
     */
    static String shortProcessor(String name) {
        if (name == null) {
            return "";
        }
        String text = name.replaceAll("\\((R|TM|tm|r)\\)", "")
                .replaceAll("(?i)\\b\\d+(st|nd|rd|th) Gen\\b", "")
                .replaceAll("(?i)\\s*@.*$", "")
                .replaceAll("(?i)\\b(CPU|Processor)\\b", "")
                .replaceAll("(?i)\\b\\d+-Core\\b", "")
                .replaceAll("(?i)\\s+(with|w/) Radeon.*$", "")
                .replaceAll("\\s{2,}", " ")
                .strip();
        return text.isEmpty() ? name.strip() : text;
    }

    /** "Intel Core i7-1165G7" → "Core i7-1165G7": the maker goes on the line under it. */
    static String processorModel(String name) {
        String model = shortProcessor(name);
        String maker = maker(model);
        return maker.isEmpty() ? model : model.substring(maker.length()).strip();
    }

    /** "Intel · 4 cores · 8 threads". */
    static String processorLine(String name, int cores, int threads) {
        String maker = maker(shortProcessor(name));
        String counts = coresAndThreads(cores, threads);
        if (maker.isEmpty() || counts.isEmpty()) {
            return maker + counts;
        }
        return maker + " · " + counts;
    }

    private static String maker(String model) {
        for (String maker : new String[]{"Intel", "AMD", "Qualcomm", "Apple"}) {
            if (model.startsWith(maker + " ")) {
                return maker;
            }
        }
        return "";
    }

    /** "4 cores · 8 threads", "8 threads", "". */
    static String coresAndThreads(int cores, int threads) {
        String c = cores > 0 ? cores + (cores == 1 ? " core" : " cores") : "";
        String t = threads > 0 ? threads + (threads == 1 ? " thread" : " threads") : "";
        if (c.isEmpty() || t.isEmpty()) {
            return c + t;
        }
        return c + " · " + t;
    }

}
