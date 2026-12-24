package com.minecraftcitiesnetwork.craftlink.deportation;

import java.util.Optional;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DeportationReasonTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Deportation: Alt account (Expiry: None)|Alt account",
            "Deportation: Alt account (Expiry: 2027-01-03 12:00:00 UTC)|Alt account",
            "Deportation: Alt (main: Bob) (Expiry: None)|Alt (main: Bob)",
            "Deportation: Alt account (Expiry: None) - Completed 2026-12-30 09:15:00 UTC|Alt account",
            "Deportation: reworded by staff|reworded by staff",
    })
    void theTextDeportationAddedIsRemoved(String muteReason, String typed) {
        Assertions.assertEquals(Optional.of(typed), DeportationReason.parse(muteReason));
    }

    @Test
    void aReasonOfSeveralLinesIsKeptWhole() {
        Assertions.assertEquals(Optional.of("Alt account\nof Bob"),
                DeportationReason.parse("Deportation: Alt account\nof Bob (Expiry: None)"));
    }

    @Test
    void anEmptyReasonStaysEmpty() {
        Assertions.assertEquals(Optional.of(""), DeportationReason.parse("Deportation:  (Expiry: None)"));
    }

    @Test
    void otherMutesAreNotDeportations() {
        Assertions.assertEquals(Optional.empty(), DeportationReason.parse("Spam"));
        Assertions.assertEquals(Optional.empty(), DeportationReason.parse("See Deportation: rules"));
    }
}
