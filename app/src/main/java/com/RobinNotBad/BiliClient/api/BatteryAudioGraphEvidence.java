package com.RobinNotBad.BiliClient.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

/** A stricter, independent verdict for the low-battery offer only. */
final class BatteryAudioGraphEvidence {
    enum Kind { UNKNOWN, ORDINARY, INTERACTIVE }

    private BatteryAudioGraphEvidence() {}

    static Kind classify(JsonObject response, long aid, long cid) {
        if (response == null || aid <= 0 || cid <= 0
                || integer(response.get("code"), Long.MIN_VALUE) != 0) return Kind.UNKNOWN;
        JsonElement payload = response.get("data");
        if (payload == null || !payload.isJsonObject()) return Kind.UNKNOWN;
        JsonObject data = payload.getAsJsonObject();
        JsonElement interaction = data.get("interaction");
        // In observed player/v2 envelopes, ordinary videos omit the interaction key.
        // A present null/zero/malformed object is ambiguous, not affirmative evidence.
        if (interaction != null) {
            if (!interaction.isJsonObject()) return Kind.UNKNOWN;
            return integer(interaction.getAsJsonObject().get("graph_version"), -1) > 0
                    ? Kind.INTERACTIVE : Kind.UNKNOWN;
        }

        // No interaction is meaningful only in a recognizable response for this exact part.
        // Empty/partial objects, malformed interaction objects and unrelated parts fail closed.
        if (integer(data.get("aid"), -1) != aid || integer(data.get("cid"), -1) != cid) {
            return Kind.UNKNOWN;
        }
        JsonElement viewPoints = data.get("view_points");
        if (viewPoints != null && viewPoints.isJsonArray()) return Kind.ORDINARY;
        JsonElement subtitle = data.get("subtitle");
        if (subtitle != null && subtitle.isJsonObject()) {
            JsonElement tracks = subtitle.getAsJsonObject().get("subtitles");
            if (tracks != null && tracks.isJsonArray()) return Kind.ORDINARY;
        }
        return Kind.UNKNOWN;
    }

    private static long integer(JsonElement element, long fallback) {
        if (element == null || !element.isJsonPrimitive()) return fallback;
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (!primitive.isNumber()) return fallback;
        try {
            return Long.parseLong(primitive.getAsString());
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }
}
