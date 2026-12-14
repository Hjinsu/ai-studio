package com.aistudio.production.research;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.aistudio.production.research.ResearchSources.Found;
import com.aistudio.production.research.ResearchSources.Provider;

/** Test sources: a reply holds one document per line, "tier|title|text". */
final class ResearchSourcesTestAccess {
    private ResearchSourcesTestAccess() {}

    static final class LineSource implements ResearchSources.Source {
        private final Provider provider;

        LineSource(Provider provider) {
            this.provider = provider;
        }

        @Override
        public Provider provider() {
            return provider;
        }

        @Override
        public String host() {
            return provider.name().toLowerCase(Locale.ROOT) + ".test";
        }

        @Override
        public Set<String> mediaTypes() {
            return Set.of("application/json");
        }

        @Override
        public URI search(List<String> words, int max) {
            return URI.create("https://" + host() + "/s?q=" + String.join("+", words));
        }

        @Override
        public List<Found> parse(byte[] body) {
            List<Found> found = new ArrayList<>();
            for (String line : new String(body, StandardCharsets.UTF_8).split("\n")) {
                if (line.isBlank()) {
                    continue;
                }
                String[] parts = line.split("[|]", 3);
                found.add(new Found(provider, "ABSTRACT", parts[0], "https://doi.org/10.1/" + Math.abs(
                        parts[1].hashCode()), parts[1], "Journal", null, null, "CC0", null, parts[2]));
            }
            return found;
        }
    }
}
