package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.Stopping;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.vote.VoteRecord;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Talks to the forum over HTTP. Every request goes to {@code index.php?api/craftlink/<path>},
 * which works on every forum; the shorter {@code /api/...} form needs URL rewriting.
 */
public final class HttpForumApi implements ForumApi {

    private static final String ALREADY_LINKED = "craftlink_already_linked";
    private static final String APPEALS_OFF = "craftlink_appeals_off";
    private static final String LEASE_NOT_HELD = "craftlink_lease_not_held";
    private static final String NOT_HELD = "craftlink_job_not_held";
    // XenForo's codes for a missing or unknown key. A missing key comes back as 400, not 401.
    private static final Set<String> KEY_ERRORS = Set.of("no_api_key_in_request", "api_key_not_found");

    private final HttpClient http;
    private final Supplier<ForumConnection> connection;
    private final Duration timeout;
    // Whether the forum said at the last handshake that it takes batches. Older forums get one request per item.
    private volatile boolean batch;
    // The same for punishments.
    private volatile boolean punishments;
    // For staff actions.
    private volatile boolean actions;
    // For the codes on the ban screen, whether or not appeals are turned on.
    private volatile boolean appeals;
    // For votes.
    private volatile boolean votes;

    /**
     * @param http built with HTTP/1.1, so no server is offered an h2c upgrade it may reject
     * @param connection read on every request, so a reload takes effect at once
     */
    public HttpForumApi(@NotNull HttpClient http, @NotNull Supplier<ForumConnection> connection) {
        this(http, connection, REQUEST_TIMEOUT);
    }

    /** @param timeout the most one request may take; shorter in tests */
    HttpForumApi(@NotNull HttpClient http, @NotNull Supplier<ForumConnection> connection, @NotNull Duration timeout) {
        this.http = http;
        this.connection = connection;
        this.timeout = timeout;
    }

    @Override
    public @NotNull Handshake handshake() {
        Handshake handshake = ForumJson.handshake(send("GET", "handshake", null).successBody());
        this.batch = handshake.batch();
        this.punishments = handshake.punishments();
        this.actions = handshake.actions();
        this.appeals = handshake.appeals();
        this.votes = handshake.votes();
        return handshake;
    }

    @Override
    public @NotNull LinkCodeOutcome requestLinkCode(@NotNull UUID player, @NotNull String name) {
        Reply reply = send("POST", "link-codes", playerBody(player, name));
        return reply.expectedError(409, ALREADY_LINKED)
                .<LinkCodeOutcome>map(error -> new LinkCodeOutcome.AlreadyLinked(
                        error.params().getOrDefault("forum_username", "")))
                .orElseGet(() -> new LinkCodeOutcome.Issued(ForumJson.linkCodeUrl(reply.successBody())));
    }

    private static @NotNull JsonObject playerBody(@NotNull UUID player, @NotNull String name) {
        JsonObject body = new JsonObject();
        body.addProperty("uuid", player.toString());
        body.addProperty("name", name);
        return body;
    }

    @Override
    public @NotNull ClaimedJobs claimJobs(int limit, @NotNull Set<String> types) {
        JsonObject body = new JsonObject();
        body.addProperty("limit", limit);
        if (this.actions) {
            body.add("types", array(types));
        }
        return ForumJson.claim(send("POST", "jobs/claim", body).successBody());
    }

    @Override
    public @NotNull List<GroupResult> reportGroups(@NotNull List<GroupReport> reports) {
        if (!this.batch) {
            return reportOneAtATime(reports);
        }
        JsonArray players = new JsonArray();
        reports.forEach(report -> players.add(reportBody(report)));
        JsonObject body = new JsonObject();
        body.add("players", players);
        return ForumJson.groupResults(send("POST", "players/groups-batch", body).successBody(), reports.size());
    }

    /**
     * For a forum without batches: one request per player. A server error fails that player and sends
     * no more, since the whole forum may be failing. An outage is thrown.
     */
    private @NotNull List<GroupResult> reportOneAtATime(@NotNull List<GroupReport> reports) {
        List<GroupResult> results = new ArrayList<>();
        boolean serverError = false;
        for (GroupReport report : reports) {
            if (serverError) {
                results.add(GroupResult.NOT_SENT);
                continue;
            }
            try {
                send("POST", "players/groups", reportBody(report)).successUnless(404, ForumJson.NOT_LINKED);
                results.add(GroupResult.TAKEN);
            } catch (ForumException failure) {
                if (ForumException.isOutage(failure)) {
                    throw failure;
                }
                serverError = failure.kind() == ForumException.Kind.SERVER_ERROR;
                results.add(serverError ? GroupResult.STORE_FAILED : GroupResult.refused(failure.getMessage()));
            }
        }
        return results;
    }

    private static @NotNull JsonObject reportBody(@NotNull GroupReport report) {
        JsonObject body = new JsonObject();
        body.addProperty("uuid", report.player().toString());
        if (report.name() != null) {
            body.addProperty("name", report.name());
        }
        body.add("groups", sortedArray(report.groups()));
        body.add("tracks", sortedArray(report.tracks()));
        return body;
    }

    @Override
    public boolean reportStatus(@NotNull ServerStatus status, @NotNull UUID instance) {
        JsonObject body = new JsonObject();
        body.addProperty("players_online", status.playersOnline());
        body.addProperty("players_max", status.playersMax());
        body.addProperty("instance_id", instance.toString());
        // A report without the field says that this server can do none.
        if (this.actions && !status.actions().isEmpty()) {
            body.add("actions", array(status.actions()));
        }
        return ForumJson.sharedKey(send("POST", "servers/status", body).successBody());
    }

    @Override
    public void complete(@NotNull List<Long> jobIds) {
        if (!this.batch) {
            for (long jobId : jobIds) {
                send("POST", "jobs/" + jobId + "/complete", null).successUnless(404, NOT_HELD);
            }
            return;
        }
        JsonArray ids = new JsonArray();
        jobIds.forEach(ids::add);
        JsonObject body = new JsonObject();
        body.add("ids", ids);
        send("POST", "jobs/complete-batch", body).successBody();
    }

    @Override
    public void fail(long jobId, @NotNull String reason) {
        JsonObject body = new JsonObject();
        body.addProperty("reason", reason);
        send("POST", "jobs/" + jobId + "/fail", body).successUnless(404, NOT_HELD);
    }

    @Override
    public void answer(long jobId, @NotNull ActionAnswer answer) {
        JsonObject body = new JsonObject();
        body.addProperty("code", answer.code().wireName());
        body.addProperty("reason", answer.refusal() == null ? null : answer.refusal().wireName());
        body.add("warnings", sortedArray(
                answer.warnings().stream().map(ActionAnswer.Warning::wireName).collect(Collectors.toSet())));
        PunishmentRecord now = answer.now();
        if (now == null) {
            body.add("punishment", JsonNull.INSTANCE);
        } else {
            JsonObject punishment = new JsonObject();
            punishment.addProperty("reason", now.reason());
            punishment.addProperty("ends_at", seconds(now.endsAt()));
            punishment.addProperty("lifted", now.lifted());
            body.add("punishment", punishment);
        }
        send("POST", "jobs/" + jobId + "/result", body).successUnless(404, NOT_HELD);
    }

    @Override
    public @NotNull Optional<AppealCode> requestAppealCode(@NotNull UUID player, @NotNull String name,
                                                           @NotNull Duration limit) {
        if (!this.appeals) {
            return Optional.empty();
        }
        Reply reply = send("POST", "appeal-codes", playerBody(player, name),
                limit.compareTo(this.timeout) < 0 ? limit : this.timeout);
        // Checked first: any other refusal with a code is about the API key.
        return reply.expectedError(403, APPEALS_OFF).isPresent() ? Optional.empty()
                : Optional.of(ForumJson.appealCode(reply.successBody()));
    }

    @Override
    public @NotNull PunishmentLease leasePunishments(@NotNull String source, @NotNull UUID instance, @NotNull Set<String> labels) {
        if (!this.punishments) {
            return new PunishmentLease.Unsupported();
        }
        JsonObject body = new JsonObject();
        body.addProperty("source", source);
        body.addProperty("instance_id", instance.toString());
        body.add("labels", sortedArray(labels));
        return ForumJson.punishmentLease(send("POST", "punishments/lease", body).successBody());
    }

    @Override
    public @NotNull OpenPunishmentPage openPunishments(@NotNull String source, long after) {
        return ForumJson.openPunishments(
                send("GET", "punishments/open&source=" + source + "&after=" + after, null).successBody());
    }

    @Override
    public @NotNull PunishmentReply reportPunishments(@NotNull String source, @NotNull UUID instance,
                                                      @NotNull PunishmentBatch report) {
        JsonObject body = new JsonObject();
        body.addProperty("source", source);
        body.addProperty("instance_id", instance.toString());
        // What there is none of is left out, since only the lease holder may send the last three.
        if (!report.punishments().isEmpty()) {
            JsonArray items = new JsonArray();
            report.punishments().forEach(punishment -> items.add(punishmentBody(punishment)));
            body.add("punishments", items);
        }
        if (!report.removed().isEmpty()) {
            JsonArray ids = new JsonArray();
            report.removed().forEach(ids::add);
            body.add("removed", ids);
        }
        if (report.cursor() != null) {
            JsonObject cursor = new JsonObject();
            cursor.addProperty("started_at", report.cursor().startedAt().getEpochSecond());
            cursor.addProperty("id", report.cursor().id());
            body.add("cursor", cursor);
        }
        if (report.historyEnd()) {
            body.addProperty("history_end", true);
        }
        Reply reply = send("POST", "punishments/batch", body);
        if (reply.expectedError(409, LEASE_NOT_HELD).isPresent()) {
            return new PunishmentReply.LeaseNotHeld();
        }
        return new PunishmentReply.Results(ForumJson.punishmentResults(reply.successBody(), report.punishments().size()));
    }

    private static @NotNull JsonObject punishmentBody(@NotNull PunishmentRecord punishment) {
        JsonObject body = new JsonObject();
        body.addProperty("id", punishment.id());
        body.addProperty("type", punishment.type().wireName());
        body.addProperty("uuid", punishment.player().toString());
        body.addProperty("name", punishment.name());
        body.addProperty("reason", punishment.reason());
        body.addProperty("staff_uuid", text(punishment.staff()));
        body.addProperty("staff_name", punishment.staffName());
        body.addProperty("started_at", punishment.startedAt().getEpochSecond());
        body.addProperty("ends_at", seconds(punishment.endsAt()));
        body.addProperty("lifted", punishment.lifted());
        body.addProperty("lifted_at", seconds(punishment.liftedAt()));
        body.addProperty("lifted_by_uuid", text(punishment.liftedBy()));
        body.addProperty("lifted_by_name", punishment.liftedByName());
        return body;
    }

    @Override
    public @NotNull Optional<List<VoteResult>> reportVotes(@NotNull List<VoteRecord> votes) {
        if (!this.votes) {
            return Optional.empty();
        }
        JsonArray items = new JsonArray();
        for (VoteRecord vote : votes) {
            JsonObject item = new JsonObject();
            item.addProperty("id", vote.id().toString());
            item.addProperty("uuid", vote.player().toString());
            item.addProperty("name", vote.name());
            item.addProperty("site", vote.site());
            item.addProperty("voted_at", vote.votedAt().getEpochSecond());
            items.add(item);
        }
        JsonObject body = new JsonObject();
        body.add("votes", items);
        return Optional.of(ForumJson.voteResults(send("POST", "votes/batch", body).successBody(), votes.size()));
    }

    private static @Nullable String text(@Nullable UUID uuid) {
        return uuid == null ? null : uuid.toString();
    }

    private static @Nullable Long seconds(@Nullable Instant time) {
        return time == null ? null : time.getEpochSecond();
    }

    private @NotNull Reply send(@NotNull String method, @NotNull String path, @Nullable JsonObject body) {
        return send(method, path, body, this.timeout);
    }

    private @NotNull Reply send(@NotNull String method, @NotNull String path, @Nullable JsonObject body,
                                @NotNull Duration limit) {
        ForumConnection target = this.connection.get();
        HttpRequest.Builder request;
        try {
            request = HttpRequest.newBuilder(URI.create(target.baseUrl() + "/index.php?api/craftlink/" + path));
        } catch (IllegalArgumentException ex) {
            throw new ForumException(ForumException.Kind.UNREACHABLE,
                    "forum-url is not a valid address: " + target.baseUrl(), ex);
        }
        request.header("XF-Api-Key", target.apiKey());
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            // Exactly this value: XenForo ignores a JSON body when a charset follows it.
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
        }
        // Bounded here as a whole, connecting and body included: a request's own timeout stops once
        // the headers arrive.
        CompletableFuture<HttpResponse<String>> exchange =
                this.http.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());
        try {
            HttpResponse<String> response = exchange.get(limit.toNanos(), TimeUnit.NANOSECONDS);
            return new Reply(response.statusCode(), response.body(), retryAfter(response));
        } catch (TimeoutException ex) {
            exchange.cancel(true);
            throw new ForumException(ForumException.Kind.UNREACHABLE,
                    "No complete reply from " + target.baseUrl() + " within " + limit.toMillis() + " ms", ex);
        } catch (ExecutionException ex) {
            throw new ForumException(ForumException.Kind.UNREACHABLE,
                    "Can't reach " + target.baseUrl() + ": " + ex.getCause(), ex.getCause());
        } catch (InterruptedException ex) {
            exchange.cancel(true);
            throw Stopping.interrupted(ex);
        }
    }

    /** A Retry-After header in seconds, as rate limiters send it; null when missing or a date. */
    private static @Nullable Duration retryAfter(@NotNull HttpResponse<String> response) {
        return response.headers().firstValue("Retry-After")
                .filter(value -> value.trim().matches("\\d{1,9}"))
                .map(value -> Duration.ofSeconds(Long.parseLong(value.trim())))
                .orElse(null);
    }

    /** Sorted, so the same report always has the same body. */
    private static @NotNull JsonArray sortedArray(@NotNull Set<String> values) {
        return array(new TreeSet<>(values));
    }

    private static @NotNull JsonArray array(@NotNull Set<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }

    /** One forum reply. Every way a reply can fail is decided here. */
    private record Reply(int status, @NotNull String body, @Nullable Duration retryAfter) {

        /** The error, when the reply is exactly this expected one. */
        @NotNull Optional<ForumError> expectedError(int expectedStatus, @NotNull String code) {
            return this.status == expectedStatus
                    ? ForumJson.error(this.body).filter(error -> code.equals(error.code()))
                    : Optional.empty();
        }

        /** Like {@link #successBody()}, but this expected error also counts as success. */
        void successUnless(int expectedStatus, @NotNull String code) {
            if (expectedError(expectedStatus, code).isEmpty()) {
                successBody();
            }
        }

        @NotNull String successBody() {
            if (this.status >= 200 && this.status < 300) {
                return this.body;
            }
            Optional<ForumError> error = ForumJson.error(this.body);
            String detail = error.map(e -> e.code() + ": " + e.message()).orElse("HTTP " + this.status);
            ForumException.Kind kind;
            String message;
            boolean refused = this.status == 401 || this.status == 403;
            if (refused && error.isPresent() || error.map(e -> KEY_ERRORS.contains(e.code())).orElse(false)) {
                kind = ForumException.Kind.KEY_REJECTED;
                message = detail;
            } else if (refused) {
                // Not from the forum, which always gives a code: a firewall in front of it, which may only
                // dislike what this one request says.
                kind = ForumException.Kind.BAD_RESPONSE;
                message = "Something in front of the forum, such as a firewall, refused the request: " + detail;
            } else if (this.status == 429) {
                // Rate limited, by the forum or a proxy in front of it: wait, like an outage.
                kind = ForumException.Kind.UNREACHABLE;
                message = "The forum is turning away too many requests: " + detail;
            } else if (proxyAnswered(this.status)) {
                kind = ForumException.Kind.UNREACHABLE;
                message = "The forum can't be reached: " + detail;
            } else if (this.status >= 500) {
                kind = ForumException.Kind.SERVER_ERROR;
                message = "The forum had an error: " + detail;
            } else {
                kind = ForumException.Kind.BAD_RESPONSE;
                message = "Unexpected reply from the forum: " + detail;
            }
            throw new ForumException(kind, message, this.retryAfter);
        }

        /**
         * A proxy in front of the forum answered for it, so the forum itself wasn't reached: a bad
         * gateway, unavailable or timeout (502 to 504), or Cloudflare's own codes for a forum server it
         * couldn't reach or get a valid answer from (520 to 526, and 530).
         */
        private static boolean proxyAnswered(int status) {
            return status >= 502 && status <= 504 || status >= 520 && status <= 526 || status == 530;
        }
    }
}
