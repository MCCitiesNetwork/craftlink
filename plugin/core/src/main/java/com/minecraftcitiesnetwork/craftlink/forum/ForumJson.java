package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionRequest;
import com.minecraftcitiesnetwork.craftlink.punishment.Edit;
import com.minecraftcitiesnetwork.craftlink.punishment.End;
import com.minecraftcitiesnetwork.craftlink.punishment.HistoryCursor;
import com.minecraftcitiesnetwork.craftlink.punishment.OpenPunishment;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentType;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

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
        List<String> features = features(root);
        return new Handshake(integer(root, "api_version"), string(root, "server_name"), features.contains("batch"),
                features.contains("punishments"), features.contains("actions"), features.contains("appeals"),
                features.contains("votes"));
    }

    /** The address of a new link code. */
    public static @NotNull String linkCodeUrl(@NotNull String body) {
        return string(object(body), "url");
    }

    static @NotNull AppealCode appealCode(@NotNull String body) {
        JsonObject root = object(body);
        JsonElement code = root.get("code");
        return new AppealCode(string(root, "url"), code != null && code.isJsonNull() ? null : string(root, "code"));
    }

    /** Whether a status reply says another server reports with this key. A forum that doesn't say means no. */
    public static boolean sharedKey(@NotNull String body) {
        JsonObject root = object(body);
        return root.has("shared_key") && bool(root, "shared_key");
    }

    /** Each player's result in a groups-batch reply, in order. A player who isn't linked counts as taken. */
    public static @NotNull List<GroupResult> groupResults(@NotNull String body, int expected) {
        return results(body, expected, GroupResult.TAKEN, code -> switch (code) {
            case NOT_LINKED -> GroupResult.TAKEN;
            case REPORT_FAILED -> GroupResult.STORE_FAILED;
            default -> GroupResult.refused(code);
        });
    }

    /** Each punishment's result in a batch reply, in order. */
    static @NotNull List<PunishmentResult> punishmentResults(@NotNull String body, int expected) {
        return results(body, expected, new PunishmentResult.Stored(), code -> REPORT_FAILED.equals(code)
                ? new PunishmentResult.StoreFailed() : new PunishmentResult.Refused(code));
    }

    /** Each vote's result in a batch reply, in order. */
    static @NotNull List<VoteResult> voteResults(@NotNull String body, int expected) {
        return results(body, expected, new VoteResult.Done(), code -> REPORT_FAILED.equals(code)
                ? new VoteResult.StoreFailed() : new VoteResult.Refused(code));
    }

    static @NotNull PunishmentLease punishmentLease(@NotNull String body) {
        JsonObject root = object(body);
        if (!bool(root, "granted")) {
            return new PunishmentLease.Refused();
        }
        JsonElement cursor = root.get("cursor");
        if (cursor == null || !cursor.isJsonNull() && !cursor.isJsonObject()) {
            throw missing("cursor");
        }
        return new PunishmentLease.Granted(cursor.isJsonNull() ? null
                : new HistoryCursor(Instant.ofEpochSecond(longValue(cursor.getAsJsonObject(), "started_at")),
                        longValue(cursor.getAsJsonObject(), "id")), bool(root, "full_read"));
    }

    static @NotNull OpenPunishmentPage openPunishments(@NotNull String body) {
        JsonObject root = object(body);
        JsonElement list = root.get("punishments");
        if (list == null || !list.isJsonArray()) {
            throw missing("punishments");
        }
        List<OpenPunishment> found = new ArrayList<>();
        for (JsonElement element : list.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                throw missing("punishments[]");
            }
            JsonObject item = element.getAsJsonObject();
            found.add(new OpenPunishment(longValue(item, "id"), punishmentType(string(item, "type")),
                    string(item, "reason"), optionalTime(item, "ends_at")));
        }
        return new OpenPunishmentPage(List.copyOf(found), bool(root, "more"));
    }

    private static @NotNull PunishmentType punishmentType(@NotNull String wireName) {
        for (PunishmentType type : PunishmentType.values()) {
            if (type.wireName().equals(wireName)) {
                return type;
            }
        }
        throw missing("type");
    }

    /**
     * Each item's result in a batch reply, in order.
     *
     * @param stored the result of an item without a code
     * @param fromCode the result an error code stands for
     */
    private static <T> @NotNull List<T> results(@NotNull String body, int expected, @NotNull T stored,
                                                @NotNull Function<String, T> fromCode) {
        JsonElement results = object(body).get("results");
        if (results == null || !results.isJsonArray() || results.getAsJsonArray().size() != expected) {
            throw missing("results");
        }
        List<T> found = new ArrayList<>();
        for (JsonElement result : results.getAsJsonArray()) {
            if (!result.isJsonObject()) {
                throw missing("results[]");
            }
            JsonElement code = result.getAsJsonObject().get("code");
            if (code == null || code.isJsonNull()) {
                found.add(stored);
            } else if (code.isJsonPrimitive() && code.getAsJsonPrimitive().isString()) {
                found.add(fromCode.apply(code.getAsString()));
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
     * What a staff action's job asks for. Read apart from the claim, so that one this plugin can't read
     * fails alone.
     *
     * @param source the only punishment source this server can act on
     */
    public static @NotNull ActionRequest actionRequest(@NotNull Job job, @NotNull String source) {
        JsonObject payload = job.payload();
        if (!source.equals(string(payload, "source"))) {
            throw missing("source");
        }
        ActionRequest.Kind kind = switch (string(payload, "action")) {
            case "lift" -> ActionRequest.Kind.LIFT;
            case "change" -> ActionRequest.Kind.CHANGE;
            default -> throw missing("action");
        };
        Edit expected = edit(payload, "expected");
        Edit changes = edit(payload, "changes");
        boolean changesNothing = changes.reason() == null && changes.end() == null;
        if (changesNothing != (kind == ActionRequest.Kind.LIFT)) {
            throw missing("changes");
        }
        // Without the value staff saw, nothing says whether it has changed since.
        if (changes.reason() != null && expected.reason() == null || changes.end() != null && expected.end() == null) {
            throw missing("expected");
        }
        JsonObject operator = child(payload, "operator");
        JsonElement operatorId = operator.get("uuid");
        return new ActionRequest(longValue(payload, "id"), punishmentType(string(payload, "type")), job.player(), kind,
                expected, changes, string(operator, "name"),
                operatorId != null && operatorId.isJsonNull() ? null : uuid(operator, "uuid"));
    }

    /** A field that is missing isn't changed; an end of null is permanent. */
    private static @NotNull Edit edit(@NotNull JsonObject payload, @NotNull String field) {
        JsonObject edit = child(payload, field);
        return new Edit(edit.has("reason") ? string(edit, "reason") : null,
                edit.has("ends_at") ? new End(optionalTime(edit, "ends_at")) : null);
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
        JsonElement payload = element.get("payload");
        JsonObject payloadObject = payload != null && payload.isJsonObject() ? payload.getAsJsonObject() : new JsonObject();
        return new Job(longValue(element, "id"), string(element, "type"), uuid(element, "uuid"), string(element, "name"), payloadObject);
    }

    private static @NotNull UUID uuid(@NotNull JsonObject object, @NotNull String field) {
        try {
            return UUID.fromString(string(object, field));
        } catch (IllegalArgumentException ex) {
            throw missing(field);
        }
    }

    private static @NotNull JsonObject child(@NotNull JsonObject object, @NotNull String field) {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonObject()) {
            throw missing(field);
        }
        return element.getAsJsonObject();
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

    private static boolean bool(@NotNull JsonObject object, @NotNull String field) {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw missing(field);
        }
        return element.getAsBoolean();
    }

    /** A Unix time, or null when the field is null. */
    private static @Nullable Instant optionalTime(@NotNull JsonObject object, @NotNull String field) {
        JsonElement element = object.get(field);
        if (element != null && element.isJsonNull()) {
            return null;
        }
        try {
            return Instant.ofEpochSecond(longValue(object, field));
        } catch (DateTimeException outOfRange) {
            throw missing(field);
        }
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
