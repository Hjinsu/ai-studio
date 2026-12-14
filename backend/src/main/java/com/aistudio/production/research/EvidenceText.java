package com.aistudio.production.research;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic text helpers: search words from a research question, the relevance test of a document, and the
 * excerpts passed to RESEARCH. No model is involved, so the same inputs always give the same pack.
 */
final class EvidenceText {
    static final int MAX_WORDS = 6;
    static final int EXCERPT_CHARS = 1500;
    static final int EXCERPTS_PER_DOCUMENT = 2;
    private static final Pattern WORD = Pattern.compile("[a-z0-9][a-z0-9-]*[a-z0-9]|[a-z0-9]");
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+");
    private static final Set<String> STOP = Set.of("a", "an", "and", "are", "as", "at", "be", "been", "being",
            "but", "by", "can", "could", "did", "do", "does", "for", "from", "had", "has", "have", "how", "if",
            "in", "into", "is", "it", "its", "may", "might", "of", "on", "or", "our", "should", "so", "than",
            "that", "the", "their", "them", "then", "there", "these", "they", "this", "those", "to", "under",
            "up", "was", "we", "were", "what", "when", "where", "which", "while", "who", "why", "will", "with",
            "would", "you", "your", "about", "after", "before", "between", "during", "over", "through", "each",
            "other", "such", "any", "all", "more", "most", "much", "many", "very", "also", "only", "same",
            "real", "really", "actually", "happen", "happens", "happened", "suddenly", "imagine", "world",
            "earth's", "explain", "explains", "work", "works", "role", "effect", "effects", "change", "changes");

    private EvidenceText() {}

    /** Latin words of the question in order, without stop words. Hangul and other scripts give no words. */
    static List<String> words(String question) {
        if (question == null) {
            return List.of();
        }
        String text = Normalizer.normalize(question, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        Set<String> words = new LinkedHashSet<>();
        Matcher matcher = WORD.matcher(text);
        while (matcher.find() && words.size() < MAX_WORDS) {
            String word = matcher.group();
            if (word.length() >= 3 && !STOP.contains(word) && !word.chars().allMatch(Character::isDigit)) {
                words.add(word);
            }
        }
        return List.copyOf(words);
    }

    /** Distinct query words found in the title or body, as whole words. */
    static int hits(List<String> words, String title, String body) {
        String text = " " + Normalizer.normalize((title == null ? "" : title) + " " + (body == null ? "" : body),
                Normalizer.Form.NFKC).toLowerCase(Locale.ROOT) + " ";
        int hits = 0;
        for (String word : words) {
            if (Pattern.compile("(?<![a-z0-9])" + Pattern.quote(word)).matcher(text).find()) {
                hits++;
            }
        }
        return hits;
    }

    /** A document is relevant when it shares at least two query words (or all of them when there are fewer). */
    static boolean relevant(List<String> words, String title, String body) {
        return !words.isEmpty() && hits(words, title, body) >= Math.min(2, words.size());
    }

    record Span(int start, int end) {}

    /**
     * Up to {@value #EXCERPTS_PER_DOCUMENT} non-overlapping spans of whole sentences, each at most
     * {@value #EXCERPT_CHARS} characters, chosen by query words; a short body is passed as one span.
     */
    static List<Span> excerpts(String body, List<String> words) {
        if (body.length() <= EXCERPT_CHARS) {
            return List.of(new Span(0, body.length()));
        }
        List<Span> sentences = new ArrayList<>();
        Matcher matcher = SENTENCE_END.matcher(body);
        int start = 0;
        while (matcher.find()) {
            sentences.add(new Span(start, matcher.start()));
            start = matcher.end();
        }
        if (start < body.length()) {
            sentences.add(new Span(start, body.length()));
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < sentences.size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.<Integer>comparingInt(i -> -hits(words, "",
                body.substring(sentences.get(i).start(), sentences.get(i).end()))).thenComparingInt(i -> i));
        List<Span> chosen = new ArrayList<>();
        boolean[] used = new boolean[sentences.size()];
        for (int seed : order) {
            if (chosen.size() >= EXCERPTS_PER_DOCUMENT) {
                break;
            }
            if (used[seed]) {
                continue;
            }
            int from = seed;
            int to = seed;
            if (sentences.get(seed).end() - sentences.get(seed).start() > EXCERPT_CHARS) {
                continue; // a single overlong sentence cannot be quoted whole
            }
            while (true) {
                boolean grown = false;
                if (to + 1 < sentences.size() && !used[to + 1]
                        && sentences.get(to + 1).end() - sentences.get(from).start() <= EXCERPT_CHARS) {
                    to++;
                    grown = true;
                }
                if (from > 0 && !used[from - 1]
                        && sentences.get(to).end() - sentences.get(from - 1).start() <= EXCERPT_CHARS) {
                    from--;
                    grown = true;
                }
                if (!grown) {
                    break;
                }
            }
            for (int i = from; i <= to; i++) {
                used[i] = true;
            }
            chosen.add(new Span(sentences.get(from).start(), sentences.get(to).end()));
        }
        if (chosen.isEmpty()) {
            return List.of(new Span(0, Math.min(body.length(), EXCERPT_CHARS)));
        }
        chosen.sort(Comparator.comparingInt(Span::start));
        return List.copyOf(chosen);
    }
}
