package com.terrascope.auth;

import com.terrascope.auth.PasswordPolicy.Judgement;
import com.terrascope.model.account.PasswordStrength;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Locale;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordPolicyTest {

    private final PasswordPolicy policy = new PasswordPolicy();

    @ParameterizedTest
    @ValueSource(strings = {"", "a", "Tr0ub4d&r", "123456789"})
    void fewerThanTenCharactersAreTooShort(String candidate) {
        Judgement judgement = policy.judge(candidate.toCharArray(), "alex");
        assertEquals(PasswordStrength.TOO_SHORT, judgement.strength());
        assertEquals(List.of("Use at least 10 characters."), judgement.problems());
    }

    @Test
    void lengthCountsCharactersNotUtf16Units() {
        String nineEmoji = "😀".repeat(9);
        assertEquals(PasswordStrength.TOO_SHORT, policy.judge(nineEmoji.toCharArray(), null).strength());
    }

    @ParameterizedTest
    @CsvSource({
            "alexander.the.great, alexander.the.great",
            "Alexander.The.Great, alexander.the.great",
            "ALEXANDER_2026, alexander_2026"})
    void theUserNameIsRefusedIgnoringCase(String candidate, String username) {
        Judgement judgement = policy.judge(candidate.toCharArray(), username);
        assertEquals(PasswordStrength.WEAK, judgement.strength());
        assertTrue(judgement.problems().contains("Do not use your user name as the password."),
                judgement.problems().toString());
    }

    @Test
    void aPasswordThatOnlyContainsTheUserNameIsJudgedOnItsOwn() {
        assertTrue(policy.judge("alexander.the.great!7".toCharArray(), "alexander.the.great").strength().accepted());
    }

    @ParameterizedTest
    @ValueSource(strings = {"password123", "PASSWORD123", "Password123", "1234567890", "qwertyuiop", "1q2w3e4r5t",
            "iloveyou123", "Administrator", "terrascope"})
    void notoriousPasswordsAreRefusedIgnoringCase(String candidate) {
        Judgement judgement = policy.judge(candidate.toCharArray(), "alex");
        assertEquals(PasswordStrength.WEAK, judgement.strength());
        assertTrue(judgement.problems().stream().anyMatch(problem -> problem.contains("most common")),
                judgement.problems().toString());
    }

    @Test
    void everyNotoriousPasswordCouldPassTheLengthRuleAndIsLowerCase() {
        for (String notorious : PasswordPolicy.NOTORIOUS) {
            assertTrue(notorious.length() >= PasswordPolicy.SHORTEST, notorious);
            assertEquals(notorious.toLowerCase(Locale.ROOT), notorious);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"aaaaaaaaaaaa", "abababababab", "1212121212121212", "aaaa bbbb aaaa"})
    void fewDifferentCharactersAreWeak(String candidate) {
        Judgement judgement = policy.judge(candidate.toCharArray(), null);
        assertEquals(PasswordStrength.WEAK, judgement.strength());
        assertEquals(List.of("Use at least 5 different characters."), judgement.problems());
    }

    @ParameterizedTest
    @ValueSource(strings = {"sunflowerbed", "SUNFLOWERBED", "8305172946", "!?$%&/()=+*#"})
    void oneKindOfCharacterNeedsFourteen(String candidate) {
        Judgement judgement = policy.judge(candidate.toCharArray(), null);
        assertEquals(PasswordStrength.WEAK, judgement.strength());
        assertEquals(List.of("Mix letters with digits or symbols, or use at least 14 characters."),
                judgement.problems());
    }

    @ParameterizedTest
    @CsvSource({
            "sunflowerbeds14, FAIR",
            "sunflowergarden, FAIR",
            "sunflower7bed, FAIR",
            "Sunflower7bed, FAIR",
            "sunflower garden bed, FAIR",
            "sunflowergardenbedsinspring, FAIR",
            "Tr0ub4dor&3x, STRONG",
            "correct horse 42, FAIR",
            "alexander.miller, FAIR",
            "Alexander.Miller-1984, FAIR",
            "ALEXANDER_MILLER_1984, FAIR",
            "correct horse battery staple, STRONG",
            "Correct-Horse-Battery-Staple, STRONG",
            "sunFlower7bed, STRONG",
            "sunflower!7bed, STRONG",
            "Gr4ss&Sun.flower, STRONG"})
    void strengthGrowsWithLengthAndVariety(String candidate, PasswordStrength expected) {
        Judgement judgement = policy.judge(candidate.toCharArray(), "alex");
        assertEquals(expected, judgement.strength());
        assertEquals(List.of(), judgement.problems());
    }

    @ParameterizedTest
    @CsvSource({
            "Xy!alex#2026Q, alex",
            "Xy!ALEX#2026Q, Alex",
            "Q7#millerZ!9k, alexander.miller",
            "Q7#Alexander!9k, alexander_miller-1984"})
    void aPasswordContainingTheUserNameOrAPartOfItIsAtMostFair(String candidate, String username) {
        Judgement judgement = policy.judge(candidate.toCharArray(), username);
        assertEquals(PasswordStrength.FAIR, judgement.strength());
        assertEquals(List.of(), judgement.problems());
        assertEquals(PasswordStrength.STRONG, policy.judge(candidate.toCharArray(), "kim").strength());
    }

    @Test
    void shortPartsOfTheUserNameDoNotCount() {
        assertEquals(PasswordStrength.STRONG, policy.judge("Xy!al#2026Qp".toCharArray(), "al.ex").strength());
    }

    @Test
    void problemsAreEmptyExactlyWhenTheStrengthIsAccepted() {
        Random random = new Random(20260929);
        String alphabet = "aaabbbcdeXYZ0123456789 !?-_";
        for (int i = 0; i < 5_000; i++) {
            int length = random.nextInt(30);
            char[] candidate = new char[length];
            for (int c = 0; c < length; c++) {
                candidate[c] = alphabet.charAt(random.nextInt(random.nextBoolean() ? 4 : alphabet.length()));
            }
            Judgement judgement = policy.judge(candidate, "aaaabbbbcccc");
            assertEquals(judgement.strength().accepted(), judgement.problems().isEmpty(),
                    () -> new String(candidate) + " -> " + judgement);
        }
        for (String notorious : PasswordPolicy.NOTORIOUS) {
            Judgement judgement = policy.judge(notorious.toCharArray(), null);
            assertFalse(judgement.strength().accepted(), notorious);
            assertFalse(judgement.problems().isEmpty(), notorious);
        }
    }

    @Test
    void judgingLeavesTheCandidateAsItWas() {
        char[] candidate = "correct horse 42".toCharArray();
        policy.judge(candidate, "alex");
        assertArrayEquals("correct horse 42".toCharArray(), candidate);
    }
}
