package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonParser;
import com.minecraftcitiesnetwork.craftlink.ContractSamples;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class HttpForumApiTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID INSTANCE = UUID.fromString("5b4c7f0e-2d2a-4f8e-9a51-3c1e7b2f6d90");

    private FakeForumServer server;
    private HttpForumApi api;

    @BeforeEach
    void start() throws IOException {
        this.server = new FakeForumServer();
        this.api = apiFor(this.server.baseUrl());
    }

    @AfterEach
    void stop() {
        this.server.close();
    }

    @Test
    void aReplyThatStallsAfterItsHeadersTimesOut() {
        this.server.respond(200, ContractSamples.read("handshake.response.json"));
        this.server.stallBody(5000);
        HttpForumApi quick = apiFor(this.server.baseUrl(), Duration.ofMillis(300));

        long started = System.nanoTime();
        Assertions.assertEquals(ForumException.Kind.UNREACHABLE, failureKind(quick::handshake));
        Assertions.assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() < 3000);
    }

    @Test
    void anInterruptedRequestMeansStoppingNotAForumFailure() {
        this.server.respond(200, ContractSamples.read("handshake.response.json"));
        Thread.currentThread().interrupt();

        Assertions.assertThrows(CancellationException.class, () -> this.api.handshake());
        Assertions.assertTrue(Thread.interrupted(), "the interrupt is kept for the caller");
    }

    @Test
    void theHandshakeSendsTheKeyAndReadsTheReply() {
        this.server.respond(200, ContractSamples.read("handshake.response.json"));

        Handshake handshake = this.api.handshake();

        Assertions.assertEquals("Survival", handshake.serverName());
        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("GET", request.method());
        Assertions.assertEquals("/index.php", request.path());
        Assertions.assertEquals("api/craftlink/handshake", request.route());
        Assertions.assertEquals("test-key", request.apiKey());
    }

    @Test
    void aLinkCodeRequestSendsTheContractBodyWithAnExactContentType() {
        this.server.respond(200, ContractSamples.read("link-codes.response.json"));

        LinkCodeOutcome outcome = this.api.requestLinkCode(NOTCH, "Notch");

        Assertions.assertInstanceOf(LinkCodeOutcome.Issued.class, outcome);
        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("POST", request.method());
        Assertions.assertEquals("api/craftlink/link-codes", request.route());
        // XenForo only parses a JSON body when the header is exactly this, with no charset.
        Assertions.assertEquals("application/json", request.contentType());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("link-codes.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void anAlreadyLinkedConflictNamesTheForumUser() {
        this.server.respond(409, ContractSamples.read("link-codes.already-linked.response.json"));

        LinkCodeOutcome outcome = this.api.requestLinkCode(NOTCH, "Notch");

        Assertions.assertEquals(new LinkCodeOutcome.AlreadyLinked("Steve"), outcome);
    }

    @Test
    void aMissingScopeIsARejectedKey() {
        this.server.respond(403, ContractSamples.read("error.missing-scope.response.json"));

        Assertions.assertEquals(ForumException.Kind.KEY_REJECTED, failureKind(() -> this.api.handshake()));
    }

    @Test
    void anUnauthorisedReplyIsARejectedKey() {
        this.server.respond(401, errorBody("api_key_not_found"));

        Assertions.assertEquals(ForumException.Kind.KEY_REJECTED, failureKind(() -> this.api.handshake()));
    }

    @Test
    void aMissingKeyIsARejectedKey() {
        // XenForo answers 400, not 401, when the key header is empty, as with a blank api-key.
        this.server.respond(400, errorBody("no_api_key_in_request"));

        Assertions.assertEquals(ForumException.Kind.KEY_REJECTED, failureKind(() -> this.api.handshake()));
    }

    @Test
    void aServerErrorIsAServerError() {
        this.server.respond(500, "oops");

        Assertions.assertEquals(ForumException.Kind.SERVER_ERROR, failureKind(() -> this.api.handshake()));
    }

    @Test
    void aGatewayErrorMeansTheForumCantBeReached() {
        for (int status : new int[] {502, 503, 504}) {
            this.server.respond(status, "bad gateway");

            Assertions.assertEquals(ForumException.Kind.UNREACHABLE, failureKind(() -> this.api.handshake()), "HTTP " + status);
        }
    }

    @Test
    void cloudflareErrorsMeanTheForumCantBeReached() {
        for (int status : new int[] {520, 521, 522, 523, 524, 525, 526, 530}) {
            this.server.respond(status, "origin down");

            Assertions.assertEquals(ForumException.Kind.UNREACHABLE, failureKind(() -> this.api.handshake()), "HTTP " + status);
        }
    }

    @Test
    void rateLimitingHoldsSyncUpLikeAnOutageAndSaysSo() {
        this.server.respond(429, "slow down");

        ForumException failure = Assertions.assertThrows(ForumException.class, () -> this.api.handshake());
        Assertions.assertEquals(ForumException.Kind.UNREACHABLE, failure.kind());
        Assertions.assertTrue(failure.getMessage().contains("too many requests"), failure.getMessage());
    }

    @Test
    void aServerErrorNextToTheProxyCodesIsStillAServerError() {
        for (int status : new int[] {501, 505, 519, 527, 529}) {
            this.server.respond(status, "oops");

            Assertions.assertEquals(ForumException.Kind.SERVER_ERROR, failureKind(() -> this.api.handshake()), "HTTP " + status);
        }
    }

    @Test
    void anUnexpectedClientErrorIsABadResponse() {
        this.server.respond(400, errorBody("craftlink_invalid_uuid"));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE,
                failureKind(() -> this.api.requestLinkCode(NOTCH, "Notch")));
    }

    @Test
    void aForumThatIsNotListeningIsUnreachable() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        HttpForumApi unreachable = apiFor("http://127.0.0.1:" + closedPort);

        Assertions.assertEquals(ForumException.Kind.UNREACHABLE, failureKind(() -> unreachable.handshake()));
    }

    @Test
    void claimingSendsTheLimitAndReadsTheJobs() {
        this.server.respond(200, ContractSamples.read("jobs-claim.response.json"));

        Assertions.assertEquals(2, this.api.claimJobs(20).jobs().size());
        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/jobs/claim", request.route());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("jobs-claim.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void completingPostsToTheJobsPath() {
        this.server.respond(200, ContractSamples.read("job-complete.response.json"));

        this.api.complete(12);

        Assertions.assertEquals("api/craftlink/jobs/12/complete", this.server.onlyRequest().route());
    }

    @Test
    void aJobAnotherServerNowHoldsIsNotAnError() {
        this.server.respond(404, errorBody("craftlink_job_not_held"));

        // Its lease ran out and another server claimed it; that server will finish it.
        Assertions.assertDoesNotThrow(() -> this.api.complete(12));
        Assertions.assertDoesNotThrow(() -> this.api.fail(12, "x"));
    }

    @Test
    void failingSendsTheReason() {
        this.server.respond(200, ContractSamples.read("job-fail.response.json"));

        this.api.fail(12, "Unknown job type: renamed");

        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/jobs/12/fail", request.route());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("job-fail.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void aGroupReportSendsTheContractBody() {
        this.server.respond(200, ContractSamples.read("players-groups.response.json"));

        this.api.reportGroups(NOTCH, "Notch", Set.of("vip", "default"), Set.of("donor"));

        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/players/groups", request.route());
        Assertions.assertEquals("application/json", request.contentType());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("players-groups.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void aGroupReportWithoutANameLeavesTheNameOut() {
        this.server.respond(200, ContractSamples.read("players-groups.response.json"));

        this.api.reportGroups(NOTCH, null, Set.of(), Set.of());

        Assertions.assertFalse(JsonParser.parseString(this.server.onlyRequest().body()).getAsJsonObject().has("name"));
    }

    @Test
    void aGroupReportForAnUnlinkedPlayerIsNotAnError() {
        this.server.respond(404, ContractSamples.read("players-groups.not-linked.response.json"));

        // Nothing for the forum to store; the report is done.
        Assertions.assertDoesNotThrow(() -> this.api.reportGroups(NOTCH, "Notch", Set.of(), Set.of()));
    }

    @Test
    void anotherNotFoundErrorIsStillABadResponse() {
        this.server.respond(404, errorBody("endpoint_not_found"));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE,
                failureKind(() -> this.api.reportGroups(NOTCH, "Notch", Set.of(), Set.of())));
    }

    @Test
    void aStatusReportSendsTheContractBodyAndReadsTheReply() {
        this.server.respond(200, ContractSamples.read("servers-status.response.json"));

        Assertions.assertFalse(this.api.reportStatus(new ServerStatus(12, 100), INSTANCE));

        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/servers/status", request.route());
        Assertions.assertEquals("application/json", request.contentType());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("servers-status.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void aStatusReplyCanSayTheKeyIsShared() {
        this.server.respond(200, ContractSamples.read("servers-status.shared-key.response.json"));

        Assertions.assertTrue(this.api.reportStatus(new ServerStatus(12, 100), INSTANCE));
    }

    @Test
    void aStatusReplyWithoutTheSharedKeyFieldMeansItIsNotShared() {
        this.server.respond(200, "{\"success\": true}");

        Assertions.assertFalse(this.api.reportStatus(new ServerStatus(12, 100), INSTANCE));
    }

    @Test
    void aSharedKeyFieldThatIsNotTrueOrFalseIsABadResponse() {
        this.server.respond(200, "{\"success\": true, \"shared_key\": \"yes\"}");

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE,
                failureKind(() -> this.api.reportStatus(new ServerStatus(12, 100), INSTANCE)));
    }

    private static @NotNull HttpForumApi apiFor(@NotNull String baseUrl) {
        return apiFor(baseUrl, ForumApi.REQUEST_TIMEOUT);
    }

    private static @NotNull HttpForumApi apiFor(@NotNull String baseUrl, @NotNull Duration timeout) {
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        return new HttpForumApi(http, () -> new ForumConnection(baseUrl, "test-key"), timeout);
    }

    private static ForumException.@NotNull Kind failureKind(@NotNull Executable call) {
        return Assertions.assertThrows(ForumException.class, call).kind();
    }

    /** A XenForo API error reply with this code. */
    private static @NotNull String errorBody(@NotNull String code) {
        return "{\"errors\":[{\"code\":\"" + code + "\",\"message\":\"x\",\"params\":[]}]}";
    }
}
