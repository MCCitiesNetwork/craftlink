package com.minecraftcitiesnetwork.craftlink.forum;

import com.google.gson.JsonObject;
import com.minecraftcitiesnetwork.craftlink.ContractSamples;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class ForumJsonTest {

    @Test
    void theHandshakeSampleParses() {
        Assertions.assertEquals(new Handshake(1, "Survival"),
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
    void aBodyWithoutErrorsIsNotAnError() {
        Assertions.assertTrue(ForumJson.error("{\"success\":true}").isEmpty());
    }

    @Test
    void aBodyMissingAFieldIsABadResponse() {
        ForumException ex = Assertions.assertThrows(ForumException.class,
                () -> ForumJson.handshake("{\"api_version\":1}"));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, ex.kind());
    }

    @Test
    void aClaimWithoutALeaseIsABadResponse() {
        ForumException ex = Assertions.assertThrows(ForumException.class, () -> ForumJson.claim("{\"jobs\":[]}"));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, ex.kind());
    }

    @Test
    void aJobWithAnInvalidUuidIsABadResponse() {
        String body = "{\"jobs\":[{\"id\":1,\"type\":\"linked\",\"uuid\":\"nope\",\"name\":\"x\",\"payload\":{}}],"
                + "\"lease_seconds\":60}";

        ForumException ex = Assertions.assertThrows(ForumException.class, () -> ForumJson.claim(body));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, ex.kind());
    }

    @Test
    void aPayloadWithoutTheForumAccountIsABadResponse() {
        ForumException ex = Assertions.assertThrows(ForumException.class, () -> ForumJson.forumUser(new JsonObject()));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, ex.kind());
    }

    @Test
    void aBodyThatIsNotJsonIsABadResponse() {
        ForumException ex = Assertions.assertThrows(ForumException.class, () -> ForumJson.handshake("<html>"));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, ex.kind());
    }
}
