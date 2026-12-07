package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;

/**
 * Reads the forum's JSON replies, as described in contract/v1. Any reply that doesn't match the
 * contract becomes a {@link ForumException} of kind {@code BAD_RESPONSE}.
 */
public final class ForumJson {

    /** The code for a player who isn't linked: nothing for the forum to store, so the report is done. */
    public static final String NOT_LINKED = "craftlink_not_linked";
    private static final String REPORT_FAILED = "craftlink_report_failed";

    private ForumJson() {
    }

    public static @NotNull Handshake handshake(@NotNull String body) {
        JsonObject root = object(body);
        return new Handshake(integer(root, "api_version"), string(root, "server_name"), features(root).contains("batch"));
    }

    /** The address of a new link code. */
    public static @NotNull String linkCodeUrl(@NotNull String body) {
        return string(object(body), "url");
    }

    /** Whether a status reply says another server reports with this key. A forum that doesn't say means no. */
    public static boolean sharedKey(@NotNull String body) {
        JsonElement element = object(body).get("shared_key");
        if (element == null) {
            return false;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw missing("shared_key");
        }
        return element.getAsBoolean();
    }

    /** Each player's result in a groups-batch reply, in order. A player who isn't linked counts as taken. */
    public static @NotNull List<GroupResult> groupResults(@NotNull String body, int expected) {
        JsonElement results = object(body).get("results");
        if (results == null || !results.isJsonArray() || results.getAsJsonArray().size() != expected) {
            throw missing("results");
        }
        List<GroupResult> found = new ArrayList<>();
        for (JsonElement result : results.getAsJsonArray()) {
            if (!result.isJsonObject()) {
                throw missing("results[]");
            }
            JsonElement code = result.getAsJsonObject().get("code");
            if (code == null || code.isJsonNull()) {
                found.add(GroupResult.TAKEN);
            } else if (code.isJsonPrimitive() && code.getAsJsonPrimitive().isString()) {
                found.add(switch (code.getAsString()) {
                    case NOT_LINKED -> GroupResult.TAKEN;
                    case REPORT_FAILED -> GroupResult.STORE_FAILED;
                    default -> GroupResult.refused(code.getAsString());
                });
            } else {
                throw missing("results[].code");
            }
        }
        return found;
    }

    /** What the forum offers beyond version 1's first calls. A forum from before the list has none. */
    private static @NotNull List<String> features(@NotNull JsonObject root) {
        JsonElement features = root.get("features");
        if (features == null || !features.isJsonArray()) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        features.getAsJsonArray().forEach(feature -> {
            if (feature.isJsonPrimitive()) {
                names.add(feature.getAsString());
            }
        });
        return names;
    }

    /** The jobs in a claim reply, and the lease the forum holds them for. */
    public static @NotNull ClaimedJobs claim(@NotNull String body) {
        JsonObject root = object(body);
        int leaseSeconds = integer(root, "lease_seconds");
        if (leaseSeconds <= 0) {
            throw missing("lease_seconds");
        }
        return new ClaimedJobs(jobs(root), Duration.ofSeconds(leaseSeconds));
    }

    private static @NotNull List<Job> jobs(@NotNull JsonObject root) {
        JsonElement jobsElement = root.get("jobs");
        if (jobsElement == null || !jobsElement.isJsonArray()) {
            throw missing("jobs");
        }
        List<Job> jobs = new ArrayList<>();
        for (JsonElement element : jobsElement.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                throw missing("jobs[]");
            }
            jobs.add(job(element.getAsJsonObject()));
        }
        return List.copyOf(jobs);
    }

    /** The forum account in a linked or unlinked job's payload. */
    public static @NotNull ForumUser forumUser(@NotNull JsonObject payload) {
        return new ForumUser(integer(payload, "forum_user_id"), string(payload, "forum_username"));
    }

    /**
     * The first error in the body, or empty when there is none to branch on: no JSON object, no
     * errors, or a first error without a code.
     */
    public static @NotNull Optional<ForumError> error(@NotNull String body) {
        JsonObject root;
        try {
            root = object(body);
        } catch (ForumException ex) {
            return Optional.empty();
        }
        JsonElement errors = root.get("errors");
        if (errors == null || !errors.isJsonArray() || errors.getAsJsonArray().isEmpty()
                || !errors.getAsJsonArray().get(0).isJsonObject()) {
            return Optional.empty();
        }
        JsonObject first = errors.getAsJsonArray().get(0).getAsJsonObject();
        String code = optionalString(first, "code");
        if (code.isEmpty()) {
            return Optional.empty();
        }
        Map<String, String> params = new HashMap<>();
        JsonElement paramsElement = first.get("params");
        // XenForo sends an empty list, not an empty object, when there are no params.
        if (paramsElement != null && paramsElement.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : paramsElement.getAsJsonObject().entrySet()) {
                if (entry.getValue().isJsonPrimitive()) {
                    params.put(entry.getKey(), entry.getValue().getAsString());
                }
            }
        }
        return Optional.of(new ForumError(code, optionalString(first, "message"), params));
    }

    private static @NotNull Job job(@NotNull JsonObject element) {
        UUID player;
        try {
            player = UUID.fromString(string(element, "uuid"));
        } catch (IllegalArgumentException ex) {
            throw new ForumException(ForumException.Kind.BAD_RESPONSE, "Invalid uuid in job", ex);
        }
        JsonElement payload = element.get("payload");
        JsonObject payloadObject = payload != null && payload.isJsonObject() ? payload.getAsJsonObject() : new JsonObject();
        return new Job(longValue(element, "id"), string(element, "type"), player, string(element, "name"), payloadObject);
    }

    private static @NotNull JsonObject object(@NotNull String body) {
        try {
            JsonElement root = JsonParser.parseString(body);
            if (!root.isJsonObject()) {
                throw new ForumException(ForumException.Kind.BAD_RESPONSE, "The reply is not a JSON object");
            }
            return root.getAsJsonObject();
        } catch (JsonParseException ex) {
            throw new ForumException(ForumException.Kind.BAD_RESPONSE, "The reply is not JSON", ex);
        }
    }

    private static @NotNull String string(@NotNull JsonObject object, @NotNull String field) {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw missing(field);
        }
        return element.getAsString();
    }

    private static @NotNull String optionalString(@NotNull JsonObject object, @NotNull String field) {
        JsonElement element = object.get(field);
        return element != null && element.isJsonPrimitive() ? element.getAsString() : "";
    }

    private static int integer(@NotNull JsonObject object, @NotNull String field) {
        long value = longValue(object, field);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw missing(field);
        }
        return (int) value;
    }

    private static long longValue(@NotNull JsonObject object, @NotNull String field) {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw missing(field);
        }
        try {
            return element.getAsLong();
        } catch (NumberFormatException ex) {
            throw missing(field);
        }
    }

    private static @NotNull ForumException missing(@NotNull String field) {
        return new ForumException(ForumException.Kind.BAD_RESPONSE, "Missing or invalid field " + field);
    }
}
