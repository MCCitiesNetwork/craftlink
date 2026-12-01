package com.minecraftcitiesnetwork.craftlink.groups;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class TrackRuleTest {

    private static final Map<String, List<String>> TRACKS = Map.of(
            "donor", List.of("vip", "mvp"),
            "staff", List.of("helper", "mod", "admin"));

    @Test
    void aPlayerHoldingAnyGroupOnATrackIsOnIt() {
        Assertions.assertEquals(Set.of("donor"), TrackRule.tracksHolding(Set.of("default", "mvp"), TRACKS));
    }

    @Test
    void aPlayerHoldingNoTrackGroupIsOnNoTrack() {
        Assertions.assertEquals(Set.of(), TrackRule.tracksHolding(Set.of("default"), TRACKS));
    }

    @Test
    void groupNamesMatchWhateverTheirCase() {
        Assertions.assertEquals(Set.of("donor", "staff"), TrackRule.tracksHolding(Set.of("VIP", "Mod"), TRACKS));
    }
}
