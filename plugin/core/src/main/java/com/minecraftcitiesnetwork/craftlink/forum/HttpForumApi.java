package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.Stopping;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Talks to the forum over HTTP. Every request goes to {@code index.php?api/craftlink/<path>},
 * which works on every forum; the shorter {@code /api/...} form needs URL rewriting.
 */
public final class HttpForumApi implements ForumApi {

    private static final String ALREADY_LINKED = "craftlink_already_linked";
    private static final String NOT_HELD = "craftlink_job_not_held";
    private static final String NOT_LINKED = "craftlink_not_linked";
    // XenForo's codes for a missing or unknown key. A missing key comes back as 400, not 401.
    private static final Set<String> KEY_ERRORS = Set.of("no_api_key_in_request", "api_key_not_found");

    private final HttpClient http;
    private final Supplier<ForumConnection> connection;
    private final Duration timeout;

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
        return ForumJson.handshake(send("GET", "handshake", null).successBody());
    }

    @Override
    public @NotNull LinkCodeOutcome requestLinkCode(@NotNull UUID player, @NotNull String name) {
        JsonObject body = new JsonObject();
        body.addProperty("uuid", player.toString());
        body.addProperty("name", name);
        Reply reply = send("POST", "link-codes", body);
        return reply.expectedError(409, ALREADY_LINKED)
                .<LinkCodeOutcome>map(error -> new LinkCodeOutcome.AlreadyLinked(
                        error.params().getOrDefault("forum_username", "")))
                .orElseGet(() -> new LinkCodeOutcome.Issued(ForumJson.linkCodeUrl(reply.successBody())));
    }

    @Override
    public @NotNull ClaimedJobs claimJobs(int limit) {
        JsonObject body = new JsonObject();
        body.addProperty("limit", limit);
        return ForumJson.claim(send("POST", "jobs/claim", body).successBody());
    }

    @Override
    public void reportGroups(@NotNull UUID player, @Nullable String name, @NotNull Set<String> groups,
                             @NotNull Set<String> tracks) {
        JsonObject body = new JsonObject();
        body.addProperty("uuid", player.toString());
        if (name != null) {
            body.addProperty("name", name);
        }
        body.add("groups", sortedArray(groups));
        body.add("tracks", sortedArray(tracks));
        send("POST", "players/groups", body).successUnless(404, NOT_LINKED);
    }

    @Override
    public boolean reportStatus(@NotNull ServerStatus status, @NotNull UUID instance) {
        JsonObject body = new JsonObject();
        body.addProperty("players_online", status.playersOnline());
        body.addProperty("players_max", status.playersMax());
        body.addProperty("instance_id", instance.toString());
        return ForumJson.sharedKey(send("POST", "servers/status", body).successBody());
    }

    @Override
    public void complete(long jobId) {
        send("POST", "jobs/" + jobId + "/complete", null).successUnless(404, NOT_HELD);
    }

    @Override
    public void fail(long jobId, @NotNull String reason) {
        JsonObject body = new JsonObject();
        body.addProperty("reason", reason);
        send("POST", "jobs/" + jobId + "/fail", body).successUnless(404, NOT_HELD);
    }

    private @NotNull Reply send(@NotNull String method, @NotNull String path, @Nullable JsonObject body) {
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
            HttpResponse<String> response = exchange.get(this.timeout.toNanos(), TimeUnit.NANOSECONDS);
            return new Reply(response.statusCode(), response.body());
        } catch (TimeoutException ex) {
            exchange.cancel(true);
            throw new ForumException(ForumException.Kind.UNREACHABLE,
                    "No complete reply from " + target.baseUrl() + " within " + this.timeout.toMillis() + " ms", ex);
        } catch (ExecutionException ex) {
            throw new ForumException(ForumException.Kind.UNREACHABLE,
                    "Can't reach " + target.baseUrl() + ": " + ex.getCause(), ex.getCause());
        } catch (InterruptedException ex) {
            exchange.cancel(true);
            throw Stopping.interrupted(ex);
        }
    }

    private static @NotNull JsonArray sortedArray(@NotNull Set<String> values) {
        JsonArray array = new JsonArray();
        // Sorted, so the same report always has the same body.
        new TreeSet<>(values).forEach(array::add);
        return array;
    }

    /** One forum reply. Every way a reply can fail is decided here. */
    private record Reply(int status, @NotNull String body) {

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
            if (this.status == 401 || this.status == 403 || error.map(e -> KEY_ERRORS.contains(e.code())).orElse(false)) {
                throw new ForumException(ForumException.Kind.KEY_REJECTED, detail);
            }
            if (this.status == 429) {
                // Rate limited, by the forum or a proxy in front of it: wait, like an outage.
                throw new ForumException(ForumException.Kind.UNREACHABLE, "The forum is turning away too many requests: "
                        + detail);
            }
            if (proxyAnswered(this.status)) {
                throw new ForumException(ForumException.Kind.UNREACHABLE, "The forum can't be reached: " + detail);
            }
            if (this.status >= 500) {
                throw new ForumException(ForumException.Kind.SERVER_ERROR, "The forum had an error: " + detail);
            }
            throw new ForumException(ForumException.Kind.BAD_RESPONSE, "Unexpected reply from the forum: " + detail);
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
