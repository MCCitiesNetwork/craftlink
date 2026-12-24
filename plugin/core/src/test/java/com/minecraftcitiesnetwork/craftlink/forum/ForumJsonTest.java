package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.ContractSamples;
import com.minecraftcitiesnetwork.craftlink.punishment.ActionRequest;
import com.minecraftcitiesnetwork.craftlink.punishment.Edit;
import com.minecraftcitiesnetwork.craftlink.punishment.End;
import com.minecraftcitiesnetwork.craftlink.punishment.PunishmentType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ForumJsonTest {

    private static final UUID NOTCH = UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5");

    @Test
    void theHandshakeSampleParses() {
        Assertions.assertEquals(new Handshake(1, "Survival", true, true, true, true, true),
                ForumJson.handshake(ContractSamples.read("handshake.response.json")));
    }

    @Test
    void theLinkCodeSampleParses() {
        Assertions.assertEquals("https://forum.example.com/index.php?craftlink/link/0123456789abcdef0123456789abcdef/",
                ForumJson.linkCodeUrl(ContractSamples.read("link-codes.response.json")));
    }

    @Test
    void theClaimSampleParsesBothJobs() {
        ClaimedJobs claim = ForumJson.claim(ContractSamples.read("jobs-claim.response.json"));
        List<Job> jobs = claim.jobs();
        Assertions.assertEquals(Duration.ofSeconds(60), claim.lease());

        Assertions.assertEquals(2, jobs.size());
        Job first = jobs.get(0);
        Assertions.assertEquals(12L, first.id());
        Assertions.assertEquals("linked", first.type());
        Assertions.assertEquals(UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5"), first.player());
        Assertions.assertEquals("Notch", first.playerName());
        Assertions.assertEquals(new ForumUser(3, "Steve"), ForumJson.forumUser(first.payload()));
    }

    @Test
    void theActionSampleParsesBothActions() {
        List<Job> jobs = ForumJson.claim(ContractSamples.read("jobs-claim.actions.response.json")).jobs();

        Assertions.assertEquals(List.of("punishment_action", "deportation_action"), jobs.stream().map(Job::type).toList());
        Assertions.assertEquals(new ActionRequest(41, PunishmentType.BAN, NOTCH, ActionRequest.Kind.CHANGE,
                new Edit("Griefing", new End(null)), new Edit("Griefing at spawn", new End(Instant.ofEpochSecond(1801353600))),
                "Forum Staff", null), ForumJson.actionRequest(jobs.get(0), "libertybans"));
        Assertions.assertEquals(new ActionRequest(42, PunishmentType.DEPORTATION,
                UUID.fromString("853c80ef-3c37-49fd-aa49-938b674adae6"), ActionRequest.Kind.LIFT, new Edit(null, null),
                new Edit(null, null), "Forum Staff", NOTCH), ForumJson.actionRequest(jobs.get(1), "libertybans"));
    }

    @Test
    void anEndOfNullIsPermanentAndAMissingOneIsNotChanged() {
        Assertions.assertEquals(new Edit(null, new End(null)), changesOf("{\"ends_at\": 5}", "{\"ends_at\": null}"));
        Assertions.assertEquals(new Edit("x", null), changesOf("{\"reason\": \"y\"}", "{\"reason\": \"x\"}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "'source': 'elsewhere', 'type': 'ban', 'action': 'lift', 'expected': {}, 'changes': {}",
            "'source': 'libertybans', 'type': 'curse', 'action': 'lift', 'expected': {}, 'changes': {}",
            "'source': 'libertybans', 'type': 'ban', 'action': 'extend', 'expected': {}, 'changes': {}",
            "'source': 'libertybans', 'type': 'ban', 'action': 'lift', 'expected': {}",
            "'source': 'libertybans', 'type': 'ban', 'action': 'change', 'expected': {}, 'changes': {}",
            "'source': 'libertybans', 'type': 'ban', 'action': 'change', 'expected': {}, 'changes': {'reason': 'x'}",
            "'source': 'libertybans', 'type': 'ban', 'action': 'change', 'expected': {'ends_at': 5}, 'changes': {'reason': 'x'}",
            "'source': 'libertybans', 'type': 'ban', 'action': 'change', 'expected': {'reason': 'y'}, 'changes': {'ends_at': null}",
            "'source': 'libertybans', 'type': 'ban', 'action': 'change', 'expected': {'ends_at': 5}, 'changes': {'ends_at': 'soon'}",
            "'source': 'libertybans', 'type': 'ban', 'action': 'change', 'expected': {'ends_at': 5}, 'changes': {'ends_at': 9000000000000000000}",
    })
    void anUnreadableActionFailsThatJobAndNotTheClaim(String fields) {
        Job job = actionJob("{'id': 1, " + fields + ", 'operator': {'name': 'S', 'uuid': null}}");

        assertBadResponse(() -> ForumJson.actionRequest(job, "libertybans"));
    }

    @Test
    void anActionWithoutAReadableOperatorIsUnreadable() {
        String action = "{'id': 1, 'source': 'libertybans', 'type': 'ban', 'action': 'lift', 'expected': {}, 'changes': {}";

        assertBadResponse(() -> ForumJson.actionRequest(actionJob(action + "}"), "libertybans"));
        assertBadResponse(() -> ForumJson.actionRequest(
                actionJob(action + ", 'operator': {'name': 'S', 'uuid': 'nope'}}"), "libertybans"));
    }

    private static @NotNull Edit changesOf(@NotNull String expected, @NotNull String changes) {
        return ForumJson.actionRequest(actionJob("{'id': 1, 'source': 'libertybans', 'type': 'ban', 'action': 'change', 'expected': "
                + expected + ", 'changes': " + changes + ", 'operator': {'name': 'S', 'uuid': null}}"), "libertybans").changes();
    }

    /** The one job of a claim reply, which reads whatever its payload holds. */
    private static @NotNull Job actionJob(@NotNull String payload) {
        return ForumJson.claim("{\"lease_seconds\": 60, \"jobs\": [{\"id\": 1, \"type\": \"punishment_action\", \"uuid\": \""
                + NOTCH + "\", \"name\": \"Notch\", \"payload\": " + payload.replace('\'', '"') + "}]}").jobs().getFirst();
    }

    @Test
    void theAppealCodeSamplesParse() {
        Assertions.assertEquals(new AppealCode("https://forum.example.com/appeals/", "KXWT-4H7R"),
                ForumJson.appealCode(ContractSamples.read("appeal-codes.response.json")));
        Assertions.assertEquals(new AppealCode("https://forum.example.com/appeals/", null),
                ForumJson.appealCode(ContractSamples.read("appeal-codes.linked.response.json")));
    }

    @Test
    void anEmptyClaimParses() {
        Assertions.assertTrue(ForumJson.claim(ContractSamples.read("jobs-claim.empty.response.json")).jobs().isEmpty());
    }

    @Test
    void theAlreadyLinkedErrorCarriesTheForumUsername() {
        ForumError error = ForumJson.error(ContractSamples.read("link-codes.already-linked.response.json")).orElseThrow();

        Assertions.assertEquals("craftlink_already_linked", error.code());
        Assertions.assertEquals("Steve", error.params().get("forum_username"));
    }

    @Test
    void anErrorWithEmptyParamsHasNoParams() {
        // XenForo encodes empty params as [] rather than {}.
        ForumError error = ForumJson.error("{\"errors\":[{\"code\":\"x\",\"message\":\"y\",\"params\":[]}]}").orElseThrow();

        Assertions.assertTrue(error.params().isEmpty());
    }

    @Test
    void anErrorWithoutACodeIsNotAnExpectedError() {
        Assertions.assertTrue(ForumJson.error("{\"errors\":[{\"message\":\"x\"}]}").isEmpty());
    }

    @Test
    void aBodyWithoutErrorsIsNotAnError() {
        Assertions.assertTrue(ForumJson.error("{\"success\":true}").isEmpty());
    }

    @Test
    void aBodyMissingAFieldIsABadResponse() {
        assertBadResponse(() -> ForumJson.handshake("{\"api_version\":1}"));
    }

    @Test
    void aClaimWithoutALeaseIsABadResponse() {
        assertBadResponse(() -> ForumJson.claim("{\"jobs\":[]}"));
    }

    @Test
    void aJobWithAnInvalidUuidIsABadResponse() {
        String body = "{\"jobs\":[{\"id\":1,\"type\":\"linked\",\"uuid\":\"nope\",\"name\":\"x\",\"payload\":{}}],"
                + "\"lease_seconds\":60}";

        assertBadResponse(() -> ForumJson.claim(body));
    }

    @Test
    void aPayloadWithoutTheForumAccountIsABadResponse() {
        assertBadResponse(() -> ForumJson.forumUser(new JsonObject()));
    }

    @Test
    void aNumberTooLargeIsABadResponse() {
        assertBadResponse(() -> ForumJson.handshake("{\"api_version\":9999999999,\"server_name\":\"x\"}"));
    }

    @Test
    void aBodyThatIsNotJsonIsABadResponse() {
        assertBadResponse(() -> ForumJson.handshake("<html>"));
    }

    @Test
    void aGroupResultThatIsNotAnObjectIsABadResponse() {
        assertBadResponse(() -> ForumJson.groupResults("{\"results\": [42]}", 1));
    }

    private static void assertBadResponse(@NotNull Executable call) {
        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, Assertions.assertThrows(ForumException.class, call).kind());
    }
}
