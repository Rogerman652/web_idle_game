package com.rogerproject.fishminer.settlement.domain;

import com.fasterxml.jackson.databind.JsonNode;

/** The same thresholds drive settlement and the progress shown by the client. */
public final class Progression {
    private Progression() {}

    public static long artRequired(JsonNode config, int level) {
        if (level >= 10) return 0;
        return config.has("artXp") ? config.path("artXp").get(level - 1).asLong()
                : requiredXp(true, false, false, level);
    }

    public static long artRequired(JsonNode config, JsonNode def, int level) {
        var curve = config.path("artCurves").path(def.path("grade").asText());
        return curve.isArray() && level < 10 ? curve.get(level - 1).asLong() : artRequired(config, level);
    }

    static long totalArtXp(JsonNode config) {
        return totalArtXp(config, config.path("arts").path("纳气诀"));
    }

    static long totalArtXp(JsonNode config, JsonNode def) {
        long total = 0;
        for (int level = 1; level < 10; level++) total += artRequired(config, def, level);
        return total;
    }

    public static long requiredXp(boolean art, boolean gathering, boolean mastery, int level) {
        if (level < 1) throw new IllegalArgumentException("Invalid level");
        if (art) return level >= 10 ? 0 : 10L * level;
        if (level >= 100) return 0;
        long square = (long) level * level;
        long required = gathering ? 3 * square + 20 : square + 5;
        return mastery ? required : 2 * required;
    }
}
