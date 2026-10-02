package com.terrascope.auth;

import com.terrascope.model.account.PasswordStrength;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Decides whether a password is acceptable and how strong it is. One judgement yields both the
 * strength and the problems, so the two cannot disagree: the problems are empty exactly when the
 * strength is accepted.
 *
 * <p>A password is refused when it
 * <ul>
 * <li>has fewer than {@value #SHORTEST} characters (TOO_SHORT),</li>
 * <li>is the user name, ignoring case,</li>
 * <li>is one of the {@linkplain #NOTORIOUS notorious passwords}, ignoring case,</li>
 * <li>uses fewer than {@value #FEWEST_DIFFERENT} different characters, or</li>
 * <li>uses one kind of character only (lower case, upper case, digits, anything else) and has
 *     fewer than {@value #LONG_ENOUGH_FOR_ONE_KIND} characters</li>
 * </ul>
 * (WEAK for all but the first). An acceptable password is STRONG when length and variety add up:
 * one point each for 12, 16 and 20 characters and one for every kind of character beyond the
 * first; three points or more make it strong, fewer make it FAIR.
 *
 * <p>Two kinds of acceptable password stay FAIR however many points they have, because guessing
 * starts with them:
 * <ul>
 * <li><b>words</b>: only letters, digits and the separators space, dot, dash and underscore, with
 *     every run of letters written like a word or a name (all lower case, all upper case, or
 *     capitalised), and fewer than {@value #WORDS_FOR_A_PASSPHRASE} runs of at least
 *     {@value #SHORTEST_WORD} letters. "alexander.miller", "Sunflower7bed" and "correct horse 42"
 *     are words; four words or more make a passphrase, which is judged by its points;</li>
 * <li><b>the user name inside</b>: the password contains the user name, or one of its parts
 *     between dots, dashes and underscores that has at least {@value #SHORTEST_WORD} characters,
 *     ignoring case.</li>
 * </ul>
 *
 * <p>Works on the characters as given and never turns the password into a string. Thread-safe.
 */
public final class PasswordPolicy {

    /** Strength and problems of one candidate. */
    public record Judgement(PasswordStrength strength, List<String> problems) {
        public Judgement {
            problems = List.copyOf(problems);
        }
    }

    static final int SHORTEST = 10;
    static final int FEWEST_DIFFERENT = 5;
    static final int LONG_ENOUGH_FOR_ONE_KIND = 14;
    static final int WORDS_FOR_A_PASSPHRASE = 4;
    static final int SHORTEST_WORD = 3;

    /** Passwords of ten characters or more that lead the lists of leaked passwords, in lower case. */
    static final List<String> NOTORIOUS = List.of(
            "1234567890", "0123456789", "0987654321", "9876543210", "12345678910", "1234567891",
            "123456789a", "a123456789", "1234567890a", "123456789abc", "1234512345", "1122334455",
            "password123", "password1234", "password12345", "passwordpassword", "password01",
            "password12", "password123!", "passw0rd123", "p@ssw0rd123", "p@ssword123", "mypassword",
            "mypassword1", "mypassword123", "qwertyuiop", "qwerty12345", "qwerty123456", "qwertyuiop123",
            "1q2w3e4r5t", "1q2w3e4r5t6y", "q1w2e3r4t5", "q1w2e3r4t5y6", "1qaz2wsx3edc", "qazwsxedcrfv",
            "zaq12wsxcde3", "asdfghjkl123", "asdfghjkl;'", "abcdefghij", "abcdefghijk", "abcdefghijkl",
            "abcd1234567", "abc1234567", "abc123abc123", "iloveyou123", "iloveyou1234", "letmein123",
            "letmein1234", "welcome123", "welcome1234", "changeme123", "administrator", "administrator1",
            "admin12345", "admin123456", "adminadmin", "rootrootroot", "football123", "baseball123",
            "superman123", "princess123", "sunshine123", "dragon12345", "monkey12345", "master12345",
            "trustno1trustno1", "1234qwerasdf", "qwer1234asdf", "terrascope", "terrascope1",
            "terrascope123");

    /**
     * @param candidate not wiped, not kept
     * @param username  the user name the password is for, or null when there is none yet
     */
    public Judgement judge(char[] candidate, String username) {
        int length = Character.codePointCount(candidate, 0, candidate.length);
        if (length < SHORTEST) {
            return new Judgement(PasswordStrength.TOO_SHORT,
                    List.of("Use at least " + SHORTEST + " characters."));
        }
        Set<Integer> different = new HashSet<>();
        boolean lower = false;
        boolean upper = false;
        boolean digit = false;
        boolean other = false;
        for (int index = 0; index < candidate.length; ) {
            int character = Character.codePointAt(candidate, index);
            index += Character.charCount(character);
            different.add(character);
            if (Character.isLowerCase(character)) {
                lower = true;
            } else if (Character.isUpperCase(character)) {
                upper = true;
            } else if (Character.isDigit(character)) {
                digit = true;
            } else {
                other = true;
            }
        }
        int kinds = (lower ? 1 : 0) + (upper ? 1 : 0) + (digit ? 1 : 0) + (other ? 1 : 0);

        List<String> problems = new ArrayList<>();
        if (username != null && sameIgnoringCase(candidate, username.strip())) {
            problems.add("Do not use your user name as the password.");
        }
        if (NOTORIOUS.stream().anyMatch(notorious -> sameIgnoringCase(candidate, notorious))) {
            problems.add("This is one of the most common passwords. Choose one that is yours alone.");
        }
        if (different.size() < FEWEST_DIFFERENT) {
            problems.add("Use at least " + FEWEST_DIFFERENT + " different characters.");
        } else if (kinds == 1 && length < LONG_ENOUGH_FOR_ONE_KIND) {
            problems.add("Mix letters with digits or symbols, or use at least " + LONG_ENOUGH_FOR_ONE_KIND
                    + " characters.");
        }
        if (!problems.isEmpty()) {
            return new Judgement(PasswordStrength.WEAK, problems);
        }
        int points = (length >= 12 ? 1 : 0) + (length >= 16 ? 1 : 0) + (length >= 20 ? 1 : 0) + (kinds - 1);
        boolean guessable = fewWords(candidate) || containsUsername(candidate, username);
        return new Judgement(points >= 3 && !guessable ? PasswordStrength.STRONG : PasswordStrength.FAIR,
                List.of());
    }

    /**
     * True when the candidate is made of words, names and numbers only (see the class comment) and
     * has fewer than {@value #WORDS_FOR_A_PASSPHRASE} words.
     */
    private static boolean fewWords(char[] candidate) {
        int words = 0;
        int index = 0;
        while (index < candidate.length) {
            char c = candidate[index];
            if (Character.isLetter(c)) {
                int end = index;
                while (end < candidate.length && Character.isLetter(candidate[end])) {
                    end++;
                }
                if (!writtenLikeAWord(candidate, index, end)) {
                    return false;
                }
                if (end - index >= SHORTEST_WORD) {
                    words++;
                }
                index = end;
            } else if (Character.isDigit(c) || c == ' ' || c == '.' || c == '-' || c == '_') {
                index++;
            } else {
                return false;
            }
        }
        return words < WORDS_FOR_A_PASSPHRASE;
    }

    /** All lower case, all upper case, or one capital followed by lower case. */
    private static boolean writtenLikeAWord(char[] text, int start, int end) {
        boolean restLower = true;
        boolean restUpper = true;
        for (int i = start + 1; i < end; i++) {
            restLower &= Character.isLowerCase(text[i]);
            restUpper &= Character.isUpperCase(text[i]);
        }
        return restLower || (restUpper && Character.isUpperCase(text[start]));
    }

    private static boolean containsUsername(char[] candidate, String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        String name = username.strip();
        if (containsIgnoringCase(candidate, name)) {
            return true;
        }
        for (String part : name.split("[._-]+")) {
            if (part.length() >= SHORTEST_WORD && containsIgnoringCase(candidate, part)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsIgnoringCase(char[] candidate, String text) {
        for (int start = 0; start + text.length() <= candidate.length; start++) {
            int i = 0;
            while (i < text.length()
                    && Character.toLowerCase(candidate[start + i]) == Character.toLowerCase(text.charAt(i))) {
                i++;
            }
            if (i == text.length()) {
                return true;
            }
        }
        return false;
    }

    private static boolean sameIgnoringCase(char[] candidate, String text) {
        if (candidate.length != text.length()) {
            return false;
        }
        for (int i = 0; i < candidate.length; i++) {
            if (Character.toLowerCase(candidate[i]) != Character.toLowerCase(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
