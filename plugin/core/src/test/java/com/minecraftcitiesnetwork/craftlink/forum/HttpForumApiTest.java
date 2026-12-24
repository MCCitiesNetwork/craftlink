package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.minecraftcitiesnetwork.craftlink.ContractSamples;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionAnswer;
import com.minecraftcitiesnetwork.craftlink.punishment.HistoryCursor;
import com.minecraftcitiesnetwork.craftlink.punishment.OpenPunishment;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentRecord;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentType;
import com.minecraftcitiesnetwork.craftlink.vote.VoteRecord;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class HttpForumApiTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");
    private static final UUID JEB = UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6");
    private static final UUID INSTANCE = UUID.fromString("5b4c7f0e-2d2a-4f8e-9a51-3c1e7b2f6d90");

    private static final Set<String> OLD_TYPES = Set.of("linked", "unlinked", "resync");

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
    void aRefusalWithoutAForumErrorCodeIsNotAboutTheKey() {
        // A firewall in front of the forum, which didn't like what the request says.
        this.server.respond(403, "<html>Blocked</html>");

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, failureKind(() -> this.api.handshake()));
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

        Assertions.assertEquals(2, this.api.claimJobs(20, OLD_TYPES).jobs().size());
        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/jobs/claim", request.route());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("jobs-claim.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void theHandshakeSaysWhetherTheForumTakesBatches() {
        this.server.respond(200, ContractSamples.read("handshake.response.json"));
        Assertions.assertTrue(this.api.handshake().batch());

        this.server.respond(200, "{\"api_version\": 1, \"server_name\": \"Survival\"}");
        Assertions.assertFalse(this.api.handshake().batch(), "a forum from before batches lists no features");
    }

    @Test
    void completingSendsOneBatchToAForumThatTakesThem() {
        batchForum();
        this.server.respondTo("api/craftlink/jobs/complete-batch", 200, ContractSamples.read("jobs-complete-batch.response.json"));

        this.api.complete(List.of(41L, 42L, 43L));

        FakeForumServer.Request request = this.server.lastRequest();
        Assertions.assertEquals("api/craftlink/jobs/complete-batch", request.route());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("jobs-complete-batch.request.json")),
                JsonParser.parseString(request.body()));
        Assertions.assertEquals(2, this.server.requests.size(), "the handshake, then one request");
    }

    @Test
    void completingOnAnOlderForumSendsOneRequestPerJob() {
        this.server.respond(200, ContractSamples.read("job-complete.response.json"));

        this.api.complete(List.of(12L, 13L));

        Assertions.assertEquals(List.of("api/craftlink/jobs/12/complete", "api/craftlink/jobs/13/complete"), routes());
    }

    @Test
    void aJobAnotherServerNowHoldsIsNotAnError() {
        this.server.respond(404, errorBody("craftlink_job_not_held"));

        // Its lease ran out and another server claimed it; that server will finish it.
        Assertions.assertDoesNotThrow(() -> this.api.complete(List.of(12L)));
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
    void groupReportsGoInOneBatchAndAnUnlinkedPlayerCountsAsTaken() {
        batchForum();
        this.server.respondTo("api/craftlink/players/groups-batch", 200, ContractSamples.read("players-groups-batch.response.json"));

        List<GroupResult> results = this.api.reportGroups(List.of(
                new GroupReport(NOTCH, "Notch", Set.of("vip", "default"), Set.of("donor")),
                new GroupReport(JEB, null, Set.of("default"), Set.of())));

        Assertions.assertEquals(List.of(GroupResult.TAKEN, GroupResult.TAKEN), results, "an unlinked player is taken too");
        FakeForumServer.Request request = this.server.lastRequest();
        Assertions.assertEquals("api/craftlink/players/groups-batch", request.route());
        Assertions.assertEquals("application/json", request.contentType());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("players-groups-batch.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void aBatchReplyGivesEachRefusedPlayersCode() {
        batchForum();
        this.server.respondTo("api/craftlink/players/groups-batch", 200, "{\"results\": [{\"uuid\": \"x\", \"code\": "
                + "\"craftlink_invalid_groups\"}, {\"uuid\": \"y\", \"code\": \"craftlink_report_failed\"}]}");

        Assertions.assertEquals(List.of(GroupResult.refused("craftlink_invalid_groups"), GroupResult.STORE_FAILED),
                this.api.reportGroups(List.of(report(NOTCH), report(JEB))));
    }

    @Test
    void aBatchReplyWithTheWrongNumberOfResultsIsABadResponse() {
        batchForum();
        this.server.respondTo("api/craftlink/players/groups-batch", 200, "{\"results\": []}");

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE,
                failureKind(() -> this.api.reportGroups(List.of(report(NOTCH)))));
    }

    @Test
    void groupReportsOnAnOlderForumGoOneAtATimeWithTheContractBody() {
        this.server.respond(200, ContractSamples.read("players-groups.response.json"));

        this.api.reportGroups(List.of(new GroupReport(NOTCH, "Notch", Set.of("vip", "default"), Set.of("donor")),
                new GroupReport(JEB, null, Set.of(), Set.of())));

        Assertions.assertEquals(List.of("api/craftlink/players/groups", "api/craftlink/players/groups"), routes());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("players-groups.request.json")),
                JsonParser.parseString(this.server.requests.get(0).body()));
        Assertions.assertFalse(JsonParser.parseString(this.server.requests.get(1).body()).getAsJsonObject().has("name"),
                "a report without a name leaves it out");
    }

    @Test
    void oneAtATimeAnUnlinkedPlayerIsTakenAndARefusalIsThatPlayersAlone() {
        this.server.respond(404, ContractSamples.read("players-groups.not-linked.response.json"));
        Assertions.assertEquals(List.of(GroupResult.TAKEN), this.api.reportGroups(List.of(report(NOTCH))));

        this.server.respond(404, errorBody("endpoint_not_found"));
        Assertions.assertInstanceOf(GroupResult.Refused.class, this.api.reportGroups(List.of(report(NOTCH))).get(0));
    }

    @Test
    void oneAtATimeAServerErrorFailsThatPlayerAndSendsNoMore() {
        // If the whole forum is failing, one request is enough.
        this.server.respond(500, "oops");

        Assertions.assertEquals(List.of(GroupResult.STORE_FAILED, GroupResult.NOT_SENT),
                this.api.reportGroups(List.of(report(NOTCH), report(JEB))));
        Assertions.assertEquals(1, this.server.requests.size());
    }

    @Test
    void oneAtATimeAnOutageIsThrown() {
        this.server.respond(503, "down");

        Assertions.assertEquals(ForumException.Kind.UNREACHABLE, failureKind(() -> this.api.reportGroups(List.of(report(NOTCH)))));
    }

    @Test
    void aRateLimitSaysHowLongTheForumAsksToWait() {
        this.server.respond(429, "");
        this.server.header("Retry-After", "42");

        Assertions.assertEquals(Duration.ofSeconds(42),
                Assertions.assertThrows(ForumException.class, () -> this.api.handshake()).retryAfter());
    }

    @Test
    void aRetryAfterThatIsNotSecondsIsIgnored() {
        this.server.respond(503, "");
        this.server.header("Retry-After", "Wed, 21 Oct 2026 07:28:00 GMT");

        Assertions.assertNull(Assertions.assertThrows(ForumException.class, () -> this.api.handshake()).retryAfter());
    }

    @Test
    void aStatusReportSendsTheContractBodyAndReadsTheReply() {
        this.server.respond(200, ContractSamples.read("servers-status.response.json"));

        Assertions.assertFalse(this.api.reportStatus(new ServerStatus(12, 100, Set.of()), INSTANCE));

        FakeForumServer.Request request = this.server.onlyRequest();
        Assertions.assertEquals("api/craftlink/servers/status", request.route());
        Assertions.assertEquals("application/json", request.contentType());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("servers-status.request.json")),
                JsonParser.parseString(request.body()));
    }

    @Test
    void aStatusReplyCanSayTheKeyIsShared() {
        this.server.respond(200, ContractSamples.read("servers-status.shared-key.response.json"));

        Assertions.assertTrue(this.api.reportStatus(new ServerStatus(12, 100, Set.of()), INSTANCE));
    }

    @Test
    void aStatusReplyWithoutTheSharedKeyFieldMeansItIsNotShared() {
        this.server.respond(200, "{\"success\": true}");

        Assertions.assertFalse(this.api.reportStatus(new ServerStatus(12, 100, Set.of()), INSTANCE));
    }

    @Test
    void aSharedKeyFieldThatIsNotTrueOrFalseIsABadResponse() {
        this.server.respond(200, "{\"success\": true, \"shared_key\": \"yes\"}");

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE,
                failureKind(() -> this.api.reportStatus(new ServerStatus(12, 100, Set.of()), INSTANCE)));
    }

    @Test
    void theHandshakeSaysWhetherTheForumTakesActionsAndAppeals() {
        this.server.respond(200, ContractSamples.read("handshake.response.json"));
        Handshake handshake = this.api.handshake();
        Assertions.assertTrue(handshake.actions() && handshake.appeals());

        this.server.respond(200, "{\"api_version\": 1, \"server_name\": \"Survival\", \"features\": [\"batch\"]}");
        handshake = this.api.handshake();
        Assertions.assertFalse(handshake.actions() || handshake.appeals());
    }

    @Test
    void aClaimWithTypesSendsTheContractBody() {
        connect();
        this.server.respond(200, ContractSamples.read("jobs-claim.actions.response.json"));
        Set<String> types = new LinkedHashSet<>(
                List.of("linked", "unlinked", "resync", "punishment_action", "deportation_action"));

        Assertions.assertEquals(2, this.api.claimJobs(20, types).jobs().size());

        assertBody("jobs-claim.types.request.json");
    }

    @Test
    void aStatusReportWithActionsSendsTheContractBody() {
        connect();
        this.server.respond(200, ContractSamples.read("servers-status.response.json"));

        this.api.reportStatus(new ServerStatus(12, 100, new LinkedHashSet<>(List.of("punishment", "deportation"))), INSTANCE);

        assertBody("servers-status.actions.request.json");
    }

    @Test
    void aStatusReportWithoutActionsLeavesThemOut() {
        connect();
        this.server.respond(200, ContractSamples.read("servers-status.response.json"));

        this.api.reportStatus(new ServerStatus(12, 100, Set.of()), INSTANCE);

        assertBody("servers-status.request.json");
    }

    @Test
    void aForumWithoutActionsIsSentNeitherTypesNorActions() {
        this.server.respond(200, ContractSamples.read("jobs-claim.response.json"));
        this.api.claimJobs(20, OLD_TYPES);
        assertBody("jobs-claim.request.json");

        this.server.respond(200, ContractSamples.read("servers-status.response.json"));
        this.api.reportStatus(new ServerStatus(12, 100, Set.of("punishment")), INSTANCE);
        assertBody("servers-status.request.json");
    }

    @Test
    void eachAnswerSendsItsContractBody() {
        this.server.respond(200, ContractSamples.read("jobs-result.response.json"));

        this.api.answer(91, new ActionAnswer(ActionAnswer.Code.DONE, null, Set.of(),
                now("Griefing at spawn", Instant.ofEpochSecond(1801353600), false)));
        Assertions.assertEquals("api/craftlink/jobs/91/result", this.server.lastRequest().route());
        assertBody("jobs-result.request.json");

        this.api.answer(91, new ActionAnswer(ActionAnswer.Code.REFUSED, ActionAnswer.Refusal.CHANGED_SINCE, Set.of(),
                now("Griefing", null, false)));
        assertBody("jobs-result.refused.request.json");

        this.api.answer(91, new ActionAnswer(ActionAnswer.Code.DONE, null, Set.of(ActionAnswer.Warning.GROUP_NOT_REMOVED),
                now("Griefing", null, true)));
        assertBody("jobs-result.warning.request.json");

        this.api.answer(91, new ActionAnswer(ActionAnswer.Code.REFUSED, ActionAnswer.Refusal.NOT_FOUND, Set.of(), null));
        assertBody("jobs-result.gone.request.json");
    }

    @Test
    void anAnswerToAnActionAnotherServerHoldsIsNotAnError() {
        this.server.respond(404, errorBody("craftlink_job_not_held"));

        Assertions.assertDoesNotThrow(() -> this.api.answer(91,
                new ActionAnswer(ActionAnswer.Code.ALREADY_LIFTED, null, Set.of(), null)));
    }

    @Test
    void anAnswerTheForumRefusesIsAFailure() {
        this.server.respond(400, errorBody("craftlink_invalid_result"));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, failureKind(() -> this.api.answer(91,
                new ActionAnswer(ActionAnswer.Code.ALREADY_LIFTED, null, Set.of(), null))));
    }

    @Test
    void anAppealCodeRequestSendsTheContractBody() {
        connect();
        this.server.respond(200, ContractSamples.read("appeal-codes.response.json"));

        Assertions.assertEquals(Optional.of(new AppealCode("https://forum.example.com/appeals/", "KXWT-4H7R")),
                this.api.requestAppealCode(NOTCH, "Notch", Duration.ofSeconds(3)));

        Assertions.assertEquals("api/craftlink/appeal-codes", this.server.lastRequest().route());
        assertBody("appeal-codes.request.json");
    }

    @Test
    void appealsTurnedOffIsAnAnswerNotARejectedKey() {
        connect();
        this.server.respond(403, ContractSamples.read("appeal-codes.off.response.json"));

        Assertions.assertEquals(Optional.empty(), this.api.requestAppealCode(NOTCH, "Notch", Duration.ofSeconds(3)));
    }

    @Test
    void aForumWithoutAppealsIsNeverAskedForACode() {
        Assertions.assertEquals(Optional.empty(), this.api.requestAppealCode(NOTCH, "Notch", Duration.ofSeconds(3)));

        Assertions.assertTrue(this.server.requests.isEmpty());
    }

    @Test
    void theAppealCodeRequestEndsAtItsOwnLimit() {
        connect();
        this.server.respond(200, ContractSamples.read("appeal-codes.response.json"));
        this.server.stallBody(5000);

        long started = System.nanoTime();
        Assertions.assertEquals(ForumException.Kind.UNREACHABLE,
                failureKind(() -> this.api.requestAppealCode(NOTCH, "Notch", Duration.ofMillis(300))));
        Assertions.assertTrue(Duration.ofNanos(System.nanoTime() - started).toMillis() < 3000);
    }

    private static @NotNull PunishmentRecord now(@NotNull String reason, @Nullable Instant endsAt, boolean lifted) {
        return new PunishmentRecord(41, PunishmentType.BAN, NOTCH, null, reason, null, null, Instant.EPOCH, endsAt, lifted,
                null, null, null, true);
    }

    /** Checks the last request's body against a contract sample. */
    private void assertBody(@NotNull String sample) {
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read(sample)),
                JsonParser.parseString(this.server.lastRequest().body()));
    }

    @Test
    void theHandshakeSaysWhetherTheForumTakesPunishments() {
        this.server.respond(200, ContractSamples.read("handshake.response.json"));
        Assertions.assertTrue(this.api.handshake().punishments());

        this.server.respond(200, "{\"api_version\": 1, \"server_name\": \"Survival\", \"features\": [\"batch\"]}");
        Assertions.assertFalse(this.api.handshake().punishments());
    }

    @Test
    void aLeaseSendsTheContractBodyAndReadsTheCursor() {
        connect();
        this.server.respond(200, ContractSamples.read("punishments-lease.response.json"));

        PunishmentLease lease = this.api.leasePunishments("libertybans", INSTANCE, Set.of("deportation"));

        Assertions.assertEquals(new PunishmentLease.Granted(new HistoryCursor(Instant.ofEpochSecond(1798761600), 41), false), lease);
        Assertions.assertEquals("api/craftlink/punishments/lease", this.server.lastRequest().route());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("punishments-lease.request.json")),
                JsonParser.parseString(this.server.lastRequest().body()));
    }

    @Test
    void theFirstLeaseHasNoCursorAndAFullRead() {
        connect();
        this.server.respond(200, ContractSamples.read("punishments-lease.first.response.json"));

        Assertions.assertEquals(new PunishmentLease.Granted(null, true),
                this.api.leasePunishments("libertybans", INSTANCE, Set.of()));
    }

    @Test
    void aLeaseAnotherServerHoldsIsRefused() {
        connect();
        this.server.respond(200, ContractSamples.read("punishments-lease.refused.response.json"));

        Assertions.assertEquals(new PunishmentLease.Refused(), this.api.leasePunishments("libertybans", INSTANCE, Set.of()));
    }

    @Test
    void aForumWithoutPunishmentsIsNeverAskedForALease() {
        this.server.respond(200, "{\"api_version\": 1, \"server_name\": \"Survival\", \"features\": [\"batch\"]}");
        this.api.handshake();

        Assertions.assertEquals(new PunishmentLease.Unsupported(), this.api.leasePunishments("libertybans", INSTANCE, Set.of()));
        Assertions.assertEquals("api/craftlink/handshake", this.server.onlyRequest().route());
    }

    @Test
    void aPunishmentBatchSendsTheContractBodyAndReadsEachResult() {
        connect();
        this.server.respond(200, ContractSamples.read("punishments-batch.response.json"));
        Instant start = Instant.ofEpochSecond(1798761600);

        PunishmentReply reply = this.api.reportPunishments("libertybans", INSTANCE, new PunishmentBatch(List.of(
                new PunishmentRecord(42, PunishmentType.DEPORTATION, NOTCH, "Notch", "Alt account", JEB, "jeb_", start,
                        Instant.ofEpochSecond(1801353600), false, null, null, null, true),
                new PunishmentRecord(43, PunishmentType.BAN, JEB, null, "", null, "Console", start, null, true,
                        Instant.ofEpochSecond(1798765200), NOTCH, "Notch", true)),
                List.of(17L), new HistoryCursor(start, 43), true));

        Assertions.assertEquals(new PunishmentReply.Results(List.of(new PunishmentResult.Stored(),
                new PunishmentResult.Refused("craftlink_invalid_punishment"))), reply);
        Assertions.assertEquals("api/craftlink/punishments/batch", this.server.lastRequest().route());
        Assertions.assertEquals(JsonParser.parseString(ContractSamples.read("punishments-batch.request.json")),
                JsonParser.parseString(this.server.lastRequest().body()));
    }

    @Test
    void whatABatchDoesNotCarryIsLeftOut() {
        connect();
        this.server.respond(200, "{\"results\": []}");

        this.api.reportPunishments("libertybans", INSTANCE, new PunishmentBatch(List.of(), List.of(17L), null, false));

        JsonObject body = JsonParser.parseString(this.server.lastRequest().body()).getAsJsonObject();
        Assertions.assertEquals(Set.of("source", "instance_id", "removed"), body.keySet());
    }

    @Test
    void aPunishmentTheForumCouldNotStoreIsAStoreFailure() {
        connect();
        this.server.respond(200, "{\"results\": [{\"id\": 1, \"code\": \"craftlink_report_failed\"}]}");

        Assertions.assertEquals(new PunishmentReply.Results(List.of(new PunishmentResult.StoreFailed())),
                this.api.reportPunishments("libertybans", INSTANCE, onePunishment()));
    }

    @Test
    void aPunishmentReplyWithTheWrongNumberOfResultsIsABadResponse() {
        connect();
        this.server.respond(200, "{\"results\": []}");

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE,
                failureKind(() -> this.api.reportPunishments("libertybans", INSTANCE, onePunishment())));
    }

    @Test
    void losingTheLeaseIsAnAnswerNotAFailure() {
        connect();
        this.server.respond(409, ContractSamples.read("punishments-batch.lease-not-held.response.json"));

        Assertions.assertEquals(new PunishmentReply.LeaseNotHeld(), this.api.reportPunishments("libertybans", INSTANCE,
                new PunishmentBatch(List.of(), List.of(), new HistoryCursor(Instant.EPOCH, 1), false)));
    }

    @Test
    void theOpenListIsReadFromTheLastIdOfThePageBefore() {
        connect();
        this.server.respond(200, ContractSamples.read("punishments-open.response.json"));

        OpenPunishmentPage page = this.api.openPunishments("libertybans", 41);

        Assertions.assertEquals(new OpenPunishmentPage(List.of(
                new OpenPunishment(41, PunishmentType.BAN, "Griefing", null),
                new OpenPunishment(42, PunishmentType.DEPORTATION, "Alt account", Instant.ofEpochSecond(1801353600))), false), page);
        Assertions.assertEquals("GET", this.server.lastRequest().method());
        Assertions.assertEquals("api/craftlink/punishments/open&source=libertybans&after=41", this.server.lastRequest().route());
    }

    @Test
    void anOpenPunishmentOfAnUnknownTypeIsABadResponse() {
        connect();
        this.server.respond(200, "{\"punishments\": [{\"id\": 1, \"type\": \"x\", \"reason\": \"\", \"ends_at\": null}], \"more\": false}");

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, failureKind(() -> this.api.openPunishments("libertybans", 0)));
    }

    @Test
    void theHandshakeSaysWhetherTheForumTakesVotes() {
        this.server.respond(200, ContractSamples.read("handshake.response.json"));
        Assertions.assertTrue(this.api.handshake().votes());

        this.server.respond(200, "{\"api_version\": 1, \"server_name\": \"Survival\", \"features\": [\"appeals\"]}");
        Assertions.assertFalse(this.api.handshake().votes());
    }

    @Test
    void votesSendTheContractBodyAndReadEachResult() {
        connect();
        this.server.respond(200, ContractSamples.read("votes-batch.response.json"));

        Optional<List<VoteResult>> results = this.api.reportVotes(List.of(
                new VoteRecord(UUID.fromString("3f0c2a52-7f0e-4c53-9d0a-5b8f0f7f6c11"), NOTCH, "Notch", "PlanetMinecraft.com",
                        Instant.ofEpochSecond(1798162345)),
                new VoteRecord(UUID.fromString("9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d"),
                        UUID.fromString("00000000-0000-0000-0009-01f5e1c2d3a4"), ".BedrockSteve", "MineRank",
                        Instant.ofEpochSecond(1798162350))));

        Assertions.assertEquals(Optional.of(List.of(new VoteResult.Done(), new VoteResult.Refused("craftlink_invalid_vote"))), results);
        Assertions.assertEquals("api/craftlink/votes/batch", this.server.lastRequest().route());
        assertBody("votes-batch.request.json");
    }

    @Test
    void aVoteTheForumCouldNotStoreIsWorthSendingAgain() {
        connect();
        this.server.respond(200, "{\"results\": [{\"id\": \"x\", \"code\": \"craftlink_report_failed\"}]}");

        Assertions.assertEquals(Optional.of(List.of(new VoteResult.StoreFailed())), this.api.reportVotes(List.of(aVote())));
    }

    @Test
    void aVoteReplyWithTheWrongNumberOfResultsIsABadResponse() {
        connect();
        this.server.respond(200, "{\"results\": []}");

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, failureKind(() -> this.api.reportVotes(List.of(aVote()))));
    }

    @Test
    void anOlderForumIsSentNoVotes() {
        Assertions.assertEquals(Optional.empty(), this.api.reportVotes(List.of(aVote())));

        Assertions.assertEquals(List.of(), this.server.requests);
    }

    private static @NotNull VoteRecord aVote() {
        return new VoteRecord(INSTANCE, NOTCH, "Notch", "MineRank", Instant.ofEpochSecond(1));
    }

    /** Handshakes with a forum that takes punishments. Later requests get what {@code respond} says next. */
    private void connect() {
        this.server.respond(200, ContractSamples.read("handshake.response.json"));
        this.api.handshake();
    }

    private static @NotNull PunishmentBatch onePunishment() {
        return new PunishmentBatch(List.of(new PunishmentRecord(1, PunishmentType.BAN, NOTCH, null, "", null, null,
                Instant.ofEpochSecond(1), null, false, null, null, null, true)), List.of(), null, false);
    }

    /** Handshakes with a forum that takes batches, as the plugin does before anything else. */
    private void batchForum() {
        this.server.respondTo("api/craftlink/handshake", 200, ContractSamples.read("handshake.response.json"));
        this.api.handshake();
    }

    private @NotNull List<String> routes() {
        return this.server.requests.stream().map(FakeForumServer.Request::route).toList();
    }

    private static @NotNull GroupReport report(@NotNull UUID player) {
        return new GroupReport(player, "Notch", Set.of(), Set.of());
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
