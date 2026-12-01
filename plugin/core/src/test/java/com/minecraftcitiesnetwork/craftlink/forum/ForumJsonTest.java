package com.minecraftcitiesnetwork.craftlink.forum;

import com.minecraftcitiesnetwork.craftlink.ContractSamples;
import java.util.UUID;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class ForumJsonTest {

    @Test
    void theHandshakeSampleParses() {
        Assertions.assertEquals(new Handshake(1, "0.1.0", "Survival"),
                ForumJson.handshake(ContractSamples.read("handshake.response.json")));
    }

    @Test
    void theLinkCodeSampleParses() {
        Assertions.assertEquals(
                new LinkCode("https://forum.example.com/index.php?craftlink/link/0123456789abcdef0123456789abcdef/",
                        1767225600L),
                ForumJson.linkCode(ContractSamples.read("link-codes.response.json")));
    }

    @Test
    void theClaimSampleParsesBothJobs() {
        ClaimedJobs claimed = ForumJson.claimedJobs(ContractSamples.read("jobs-claim.response.json"));

        Assertions.assertEquals(60, claimed.leaseSeconds());
        Assertions.assertEquals(2, claimed.jobs().size());
        Job first = claimed.jobs().get(0);
        Assertions.assertEquals(12L, first.id());
        Assertions.assertEquals("linked", first.type());
        Assertions.assertEquals(UUID.fromString("069a79f4-44e9-4726-a5be-fca90e38aaf5"), first.player());
        Assertions.assertEquals("Notch", first.playerName());
        Assertions.assertEquals("Steve", first.payload().get("forum_username").getAsString());
        Assertions.assertEquals(3, first.payload().get("forum_user_id").getAsInt());
    }

    @Test
    void anEmptyClaimParses() {
        Assertions.assertTrue(ForumJson.claimedJobs(ContractSamples.read("jobs-claim.empty.response.json"))
                .jobs().isEmpty());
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
    void aJobWithAnInvalidUuidIsABadResponse() {
        String body = "{\"jobs\":[{\"id\":1,\"type\":\"linked\",\"uuid\":\"nope\",\"name\":\"x\",\"payload\":{}}],"
                + "\"lease_seconds\":60}";

        ForumException ex = Assertions.assertThrows(ForumException.class, () -> ForumJson.claimedJobs(body));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, ex.kind());
    }

    @Test
    void aBodyThatIsNotJsonIsABadResponse() {
        ForumException ex = Assertions.assertThrows(ForumException.class, () -> ForumJson.handshake("<html>"));

        Assertions.assertEquals(ForumException.Kind.BAD_RESPONSE, ex.kind());
    }
}
