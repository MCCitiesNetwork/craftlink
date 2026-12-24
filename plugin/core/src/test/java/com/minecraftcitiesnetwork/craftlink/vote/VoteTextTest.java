package com.minecraftcitiesnetwork.craftlink.vote;

import java.util.Optional;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class VoteTextTest {

    @ParameterizedTest
    @ValueSource(strings = {"Notch", "a", "Sixteen_letters_", ".BedrockSteve", "*Steve", "-Steve"})
    void aPossibleNameIsKeptAsTyped(String name) {
        Assertions.assertEquals(Optional.of(name), VoteText.name(name));
        Assertions.assertEquals(Optional.of(name), VoteText.name(" \t" + name + " \n"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", ".", "Seventeen_letters", "two words", "Nötch", "..Steve", "Notch;", "Notch\nJeb"})
    void anImpossibleNameIsNone(String name) {
        Assertions.assertEquals(Optional.empty(), VoteText.name(name));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " \t\n", "\u2003"})
    void aBlankSiteIsNone(String site) {
        Assertions.assertEquals(Optional.empty(), VoteText.site(site));
    }

    @Test
    void aSiteIsTrimmedAndCut() {
        Assertions.assertEquals(Optional.of("MineRank"), VoteText.site("  MineRank "));
        Assertions.assertEquals(Optional.of("x".repeat(100)), VoteText.site(" " + "x".repeat(100)));
        Assertions.assertEquals(Optional.of("x".repeat(100)), VoteText.site("x".repeat(101)));
    }

    @Test
    void theCutNeverSplitsACharacter() {
        String smile = "\uD83D\uDE00";

        Assertions.assertEquals(Optional.of("x".repeat(99)), VoteText.site("x".repeat(99) + smile));
        Assertions.assertEquals(Optional.of("x".repeat(98) + smile), VoteText.site("x".repeat(98) + smile + "x"));
    }
}
