package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonParser;
import com.minecraftcitiesnetwork.craftlink.ContractSamples;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpForumApiTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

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
    void theHandshakeSendsTheKeyAndReadsTheReply() throws Exception {
        this.server.respond(200, ContractSamples.read("handshake.response.json"));

        Handshake handshake = this.api.handshake().get(5, TimeUnit.SECONDS);

        Assertions.assertEquals("Survival", handshake.serverName());
        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("GET", request.method());
        Assertions.assertEquals("/index.php", request.path());
        Assertions.assertEquals("api/craftlink/handshake", request.route());
        Assertions.assertEquals("test-key", request.apiKey());
    }

    @Test
    void aLinkCodeRequestSendsTheContractBodyWithAnExactContentType() throws Exception {
        this.server.respond(200, ContractSamples.read("link-codes.response.json"));

        LinkCodeOutcome outcome = this.api.requestLinkCode(NOTCH, "Notch").get(5, TimeUnit.SECONDS);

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
    void anAlreadyLinkedConflictNamesTheForumUser() throws Exception {
        this.server.respond(409, ContractSamples.read("link-codes.already-linked.response.json"));

        LinkCodeOutcome outcome = this.api.requestLinkCode(NOTCH, "Notch").get(5, TimeUnit.SECONDS);

        Assertions.assertEquals(new LinkCodeOutcome.AlreadyLinked("Steve"), outcome);
    }

    @Test
    void aMissingScopeIsARejectedKey() {
        this.server.respond(403, ContractSamples.read("error.missing-scope.response.json"));

        Assertions.assertEquals(ForumException.Kind.KEY_REJECTED, failureKind(this.api.handshake()));
    }

    @Test
    void anUnauthorisedReplyIsARejectedKey() {
        this.server.respond(401, "{\"errors\":[{\"code\":\"api_key_not_found\",\"message\":\"x\",\"params\":[]}]}");

        Assertions.assertEquals(ForumException.Kind.KEY_REJECTED, failureKind(this.api.handshake()));
    }

    @Test
    void aMissingKeyIsARejectedKey() {
        // XenForo answers 400, not 401, when the key header is empty, as with a blank api-key.
        this.server.respond(400, "{\"errors\":[{\"code\":\"no_api_key_in_request\",\"message\":\"x\",\"params\":[]}]}");

        Assertions.assertEquals(ForumException.Kind.KEY_REJECTED, failureKind(this.api.handshake()));
    }

    @Test
    void aServerErrorIsAServerError() {
        this.server.respond(500, "oops");

        Assertions.assertEquals(ForumException.Kind.SERVER_ERROR, failureKind(this.api.handshake()));
    }

    @Test
    void anUnexpectedClientErrorIsABadResponse() {
        this.server.respond(400, "{\"errors\":[{\"code\":\"craftlink_invalid_uuid\",\"message\":\"x\",\"params\":[]}]}");

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE,
                failureKind(this.api.requestLinkCode(NOTCH, "Notch")));
    }

    @Test
    void aForumThatIsNotListeningIsUnreachable() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        HttpForumApi unreachable = apiFor("http://127.0.0.1:" + closedPort);

        Assertions.assertEquals(ForumException.Kind.UNREACHABLE, failureKind(unreachable.handshake()));
    }

    @Test
    void claimingSendsTheLimitAndReadsTheJobs() throws Exception {
        this.server.respond(200, ContractSamples.read("jobs-claim.response.json"));

        Assertions.assertEquals(2, this.api.claimJobs(20).get(5, TimeUnit.SECONDS).size());
        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/jobs/claim", request.route());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("jobs-claim.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void completingPostsToTheJobsPath() throws Exception {
        this.server.respond(200, ContractSamples.read("job-complete.response.json"));

        this.api.complete(12).get(5, TimeUnit.SECONDS);

        Assertions.assertEquals("api/craftlink/jobs/12/complete", this.server.onlyRequest().route());
    }

    @Test
    void aJobAnotherServerNowHoldsIsNotAnError() {
        this.server.respond(404, "{\"errors\":[{\"code\":\"craftlink_job_not_held\",\"message\":\"x\",\"params\":[]}]}");

        // Its lease ran out and another server claimed it; that server will finish it.
        Assertions.assertDoesNotThrow(() -> this.api.complete(12).get(5, TimeUnit.SECONDS));
        Assertions.assertDoesNotThrow(() -> this.api.fail(12, "x").get(5, TimeUnit.SECONDS));
    }

    @Test
    void failingSendsTheReason() throws Exception {
        this.server.respond(200, ContractSamples.read("job-fail.response.json"));

        this.api.fail(12, "Unknown job type: renamed").get(5, TimeUnit.SECONDS);

        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/jobs/12/fail", request.route());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("job-fail.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void aGroupReportSendsTheContractBody() throws Exception {
        this.server.respond(200, ContractSamples.read("players-groups.response.json"));

        this.api.reportGroups(NOTCH, "Notch", Set.of("vip", "default"), Set.of("donor")).get(5, TimeUnit.SECONDS);

        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/players/groups", request.route());
        Assertions.assertEquals("application/json", request.contentType());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("players-groups.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void aGroupReportWithoutANameLeavesTheNameOut() throws Exception {
        this.server.respond(200, ContractSamples.read("players-groups.response.json"));

        this.api.reportGroups(NOTCH, null, Set.of(), Set.of()).get(5, TimeUnit.SECONDS);

        Assertions.assertFalse(JsonParser.parseString(this.server.onlyRequest().body()).getAsJsonObject().has("name"));
    }

    @Test
    void aGroupReportForAnUnlinkedPlayerIsNotAnError() {
        this.server.respond(404, ContractSamples.read("players-groups.not-linked.response.json"));

        // Nothing for the forum to store; the report is done.
        Assertions.assertDoesNotThrow(() -> this.api.reportGroups(NOTCH, "Notch", Set.of(), Set.of()).get(5, TimeUnit.SECONDS));
    }

    @Test
    void anotherNotFoundErrorIsStillABadResponse() {
        this.server.respond(404, "{\"errors\":[{\"code\":\"endpoint_not_found\",\"message\":\"x\",\"params\":[]}]}");

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE,
                failureKind(this.api.reportGroups(NOTCH, "Notch", Set.of(), Set.of())));
    }

    @Test
    void aStatusReportSendsTheContractBody() throws Exception {
        this.server.respond(200, ContractSamples.read("servers-status.response.json"));

        this.api.reportStatus(new ServerStatus(12, 100, "26.3")).get(5, TimeUnit.SECONDS);

        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/servers/status", request.route());
        Assertions.assertEquals("application/json", request.contentType());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("servers-status.request.json")),
                JsonParser.parseString(request.body()));
    }

    private static @NotNull HttpForumApi apiFor(@NotNull String baseUrl) {
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        return new HttpForumApi(http, () -> new ForumConnection(baseUrl, "test-key"));
    }

    private static ForumException.@NotNull Kind failureKind(@NotNull CompletableFuture<?> future) {
        ExecutionException ex = Assertions.assertThrows(ExecutionException.class, () -> future.get(5, TimeUnit.SECONDS));
        ForumException cause = Assertions.assertInstanceOf(ForumException.class, ex.getCause());
        return cause.kind();
    }
}
