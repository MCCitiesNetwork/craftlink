package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.ContractSamples;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class ForumJsonTest {

    @Test
    void theHandshakeSampleParses() {
        Assertions.assertEquals(new Handshake(1, "Survival", true, true),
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
