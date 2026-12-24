package com.minecraftcitiesnetwork.craftlink.forum;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** A local HTTP server that records each request and answers with one scripted response. */
final class FakeForumServer implements AutoCloseable {

    /** {@code route} is the raw query string, such as {@code api/craftlink/handshake}. */
    record Request(@NotNull String method, @NotNull String path, @NotNull String route, @Nullable String apiKey,
                   @Nullable String contentType, @NotNull String body) {
    }

    final List<Request> requests = new ArrayList<>();
    private final HttpServer server;
    private volatile int status = 200;
    private volatile String responseBody = "{}";
    // Replies for routes starting with a prefix, ahead of the default one.
    private final Map<String, Reply> routeReplies = new ConcurrentHashMap<>();
    private final Map<String, String> headers = new ConcurrentHashMap<>();
    private volatile long stallMillis;

    FakeForumServer() throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String query = exchange.getRequestURI().getRawQuery();
            synchronized (this.requests) {
                this.requests.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        query == null ? "" : query, exchange.getRequestHeaders().getFirst("XF-Api-Key"),
                        exchange.getRequestHeaders().getFirst("Content-Type"), body));
            }
            String route = query == null ? "" : query;
            Reply reply = this.routeReplies.entrySet().stream().filter(e -> route.startsWith(e.getKey()))
                    .map(Map.Entry::getValue).findFirst().orElse(new Reply(this.status, this.responseBody));
            byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            this.headers.forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
            exchange.sendResponseHeaders(reply.status(), bytes.length);
            sleep(this.stallMillis);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        this.server.start();
    }

    /** Sends the headers at once, then waits this long before the body, as a stalled proxy would. */
    void stallBody(long millis) {
        this.stallMillis = millis;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    void respond(int newStatus, @NotNull String body) {
        this.status = newStatus;
        this.responseBody = body;
    }

    /** Answers routes starting with this prefix, such as {@code api/craftlink/handshake}, this way. */
    void respondTo(@NotNull String routePrefix, int newStatus, @NotNull String body) {
        this.routeReplies.put(routePrefix, new Reply(newStatus, body));
    }

    /** Adds this header to every reply. */
    void header(@NotNull String name, @NotNull String value) {
        this.headers.put(name, value);
    }

    @NotNull String baseUrl() {
        return "http://127.0.0.1:" + this.server.getAddress().getPort();
    }

    @NotNull Request onlyRequest() {
        synchronized (this.requests) {
            if (this.requests.size() != 1) {
                throw new AssertionError("expected one request, got " + this.requests);
            }
            return this.requests.get(0);
        }
    }

    @NotNull Request lastRequest() {
        synchronized (this.requests) {
            return this.requests.getLast();
        }
    }

    @Override
    public void close() {
        this.server.stop(0);
    }

    private record Reply(int status, String body) {
    }
}
