package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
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
import java.util.function.Supplier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Talks to the forum over HTTP. Every request goes to {@code index.php?api/craftlink/<path>},
 * which works on every forum; the shorter {@code /api/...} form needs URL rewriting.
 */
public final class HttpForumApi implements ForumApi {

    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String ALREADY_LINKED = "craftlink_already_linked";
    private static final String NOT_HELD = "craftlink_job_not_held";
    private static final String NOT_LINKED = "craftlink_not_linked";
    // XenForo's codes for a missing or unknown key. A missing key comes back as 400, not 401.
    private static final Set<String> KEY_ERRORS = Set.of("no_api_key_in_request", "api_key_not_found");

    private final HttpClient http;
    private final Supplier<ForumConnection> connection;

    /**
     * @param http built with HTTP/1.1, so no server is offered an h2c upgrade it may reject
     * @param connection read on every request, so a reload takes effect at once
     */
    public HttpForumApi(@NotNull HttpClient http, @NotNull Supplier<ForumConnection> connection) {
        this.http = http;
        this.connection = connection;
    }

    @Override
    public @NotNull CompletableFuture<Handshake> handshake() {
        return send("GET", "handshake", null).thenApply(response -> ForumJson.handshake(successBody(response)));
    }

    @Override
    public @NotNull CompletableFuture<LinkCodeOutcome> requestLinkCode(@NotNull UUID player, @NotNull String name) {
        JsonObject body = new JsonObject();
        body.addProperty("uuid", player.toString());
        body.addProperty("name", name);
        return send("POST", "link-codes", body).thenApply(response -> {
            Optional<ForumError> error = response.statusCode() == 409 ? ForumJson.error(response.body()) : Optional.empty();
            if (error.isPresent() && ALREADY_LINKED.equals(error.get().code())) {
                return new LinkCodeOutcome.AlreadyLinked(error.get().params().getOrDefault("forum_username", ""));
            }
            return new LinkCodeOutcome.Issued(ForumJson.linkCode(successBody(response)));
        });
    }

    @Override
    public @NotNull CompletableFuture<ClaimedJobs> claimJobs(int limit) {
        JsonObject body = new JsonObject();
        body.addProperty("limit", limit);
        return send("POST", "jobs/claim", body).thenApply(response -> ForumJson.claimedJobs(successBody(response)));
    }

    @Override
    public @NotNull CompletableFuture<GroupReportOutcome> reportGroups(@NotNull UUID player, @Nullable String name,
                                                                     @NotNull Set<String> groups,
                                                                     @NotNull Set<String> tracks) {
        JsonObject body = new JsonObject();
        body.addProperty("uuid", player.toString());
        if (name != null) {
            body.addProperty("name", name);
        }
        body.add("groups", sortedArray(groups));
        body.add("tracks", sortedArray(tracks));
        return send("POST", "players/groups", body).thenApply(response -> {
            if (response.statusCode() == 404) {
                Optional<ForumError> error = ForumJson.error(response.body());
                if (error.isPresent() && NOT_LINKED.equals(error.get().code())) {
                    return new GroupReportOutcome.NotLinked();
                }
            }
            successBody(response);
            return new GroupReportOutcome.Applied();
        });
    }

    @Override
    public @NotNull CompletableFuture<Void> reportStatus(@NotNull ServerStatus status) {
        JsonObject body = new JsonObject();
        body.addProperty("players_online", status.playersOnline());
        body.addProperty("players_max", status.playersMax());
        body.addProperty("version", status.version());
        return send("POST", "servers/status", body).thenAccept(HttpForumApi::successBody);
    }

    private static @NotNull JsonArray sortedArray(@NotNull Set<String> values) {
        JsonArray array = new JsonArray();
        // Sorted, so the same report always has the same body.
        new TreeSet<>(values).forEach(array::add);
        return array;
    }

    @Override
    public @NotNull CompletableFuture<Void> complete(long jobId) {
        return send("POST", "jobs/" + jobId + "/complete", null).thenAccept(HttpForumApi::successUnlessNotHeld);
    }

    @Override
    public @NotNull CompletableFuture<Void> fail(long jobId, @NotNull String reason) {
        JsonObject body = new JsonObject();
        body.addProperty("reason", reason);
        return send("POST", "jobs/" + jobId + "/fail", body).thenAccept(HttpForumApi::successUnlessNotHeld);
    }

    private @NotNull CompletableFuture<HttpResponse<String>> send(@NotNull String method, @NotNull String path,
                                                                @Nullable JsonObject body) {
        ForumConnection target = this.connection.get();
        HttpRequest.Builder request;
        try {
            request = HttpRequest.newBuilder(URI.create(target.baseUrl() + "/index.php?api/craftlink/" + path));
        } catch (IllegalArgumentException ex) {
            return CompletableFuture.failedFuture(new ForumException(ForumException.Kind.UNREACHABLE,
                    "forum-url is not a valid address: " + target.baseUrl(), ex));
        }
        request.timeout(TIMEOUT).header("XF-Api-Key", target.apiKey());
        if (body == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            // Exactly this value: XenForo ignores a JSON body when a charset follows it.
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
        }
        return this.http.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString()).handle((response, ex) -> {
            if (ex != null) {
                Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                throw new ForumException(ForumException.Kind.UNREACHABLE,
                        "Can't reach " + target.baseUrl() + ": " + cause, cause);
            }
            return response;
        });
    }

    private static void successUnlessNotHeld(@NotNull HttpResponse<String> response) {
        if (response.statusCode() == 404) {
            Optional<ForumError> error = ForumJson.error(response.body());
            if (error.isPresent() && NOT_HELD.equals(error.get().code())) {
                return;
            }
        }
        successBody(response);
    }

    private static @NotNull String successBody(@NotNull HttpResponse<String> response) {
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            return response.body();
        }
        Optional<ForumError> error = ForumJson.error(response.body());
        String detail = error.map(e -> e.code() + ": " + e.message()).orElse("HTTP " + status);
        if (status == 401 || status == 403 || error.map(e -> KEY_ERRORS.contains(e.code())).orElse(false)) {
            throw new ForumException(ForumException.Kind.KEY_REJECTED, detail);
        }
        if (status >= 500) {
            throw new ForumException(ForumException.Kind.SERVER_ERROR, "The forum had an error: " + detail);
        }
        throw new ForumException(ForumException.Kind.BAD_RESPONSE, "Unexpected reply from the forum: " + detail);
    }
}
