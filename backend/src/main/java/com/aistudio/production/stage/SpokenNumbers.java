package com.aistudio.production.stage;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Normalizes spoken cardinals before matching them against the linked evidence. */
final class SpokenNumbers {
    private static final String DIGIT = "zero|one|two|three|four|five|six|seven|eight|nine";
    private static final String TEEN = "ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen";
    private static final String TENS = "twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety";
    private static final String SEP = "[ -]+";
    private static final String SMALL = "(?:(?:" + TENS + ")(?:" + SEP + "(?:" + DIGIT + "))?|"
            + TEEN + "|" + DIGIT + ")";
    private static final String HUNDREDS = "(?:(?:a|" + DIGIT + ")" + SEP + "hundred(?:"
            + SEP + "(?:and" + SEP + ")?" + SMALL + ")?|" + SMALL + ")";
    private static final Pattern CARDINAL = Pattern.compile("\\b(?:(?:a|" + HUNDREDS + ")" + SEP
            + "thousand(?:" + SEP + "(?:and" + SEP + ")?" + HUNDREDS + ")?|" + HUNDREDS
            + ")(?: +point(?: +(?:" + DIGIT + "))+)?\\b");
    private static final Map<String, Integer> VALUES = Map.ofEntries(
            Map.entry("a", 1), Map.entry("zero", 0), Map.entry("one", 1), Map.entry("two", 2),
            Map.entry("three", 3), Map.entry("four", 4), Map.entry("five", 5), Map.entry("six", 6),
            Map.entry("seven", 7), Map.entry("eight", 8), Map.entry("nine", 9), Map.entry("ten", 10),
            Map.entry("eleven", 11), Map.entry("twelve", 12), Map.entry("thirteen", 13), Map.entry("fourteen", 14),
            Map.entry("fifteen", 15), Map.entry("sixteen", 16), Map.entry("seventeen", 17),
            Map.entry("eighteen", 18), Map.entry("nineteen", 19), Map.entry("twenty", 20),
            Map.entry("thirty", 30), Map.entry("forty", 40), Map.entry("fifty", 50), Map.entry("sixty", 60),
            Map.entry("seventy", 70), Map.entry("eighty", 80), Map.entry("ninety", 90), Map.entry("and", 0));

    private SpokenNumbers() {}

    static boolean isCardinal(String text) {
        return CARDINAL.matcher(text).matches() || text.matches("\\d+(?:\\.\\d+)?");
    }

    static Set<String> normalize(String text) {
        if (text == null) {
            return Set.of();
        }
        // A demonstrative pronoun can refer to an object without stating a quantity.
        String quantities = text.toLowerCase(Locale.ROOT)
                .replaceAll("\\b(?:that|this|the other) one(?=[.!?,;:]|$)", "it");
        return Statements.numbers(CARDINAL.matcher(quantities)
                .replaceAll(match -> decimal(match.group())));
    }

    private static String decimal(String phrase) {
        String[] parts = phrase.split(" +point +", 2);
        int total = 0;
        int part = 0;
        for (String word : parts[0].split(SEP)) {
            switch (word) {
                case "hundred" -> part *= 100;
                case "thousand" -> {
                    total += part * 1000;
                    part = 0;
                }
                default -> part += VALUES.get(word);
            }
        }
        var digits = new StringBuilder().append(total + part);
        if (parts.length == 2) {
            digits.append('.');
            for (String digit : parts[1].split(" +")) {
                digits.append(VALUES.get(digit));
            }
        }
        return digits.toString();
    }
}
