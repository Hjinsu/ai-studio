package com.aistudio.production.research;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

/**
 * V2-05C §5: synthetic replies in the documented shapes. Only entries with real abstract or extract text become
 * documents; title, DOI or URL alone never does. arXiv is a preprint, Wikipedia a reference, a journal article
 * peer reviewed (as its metadata reports).
 */
class ResearchSourcesTest {
    private final JsonMapper json = JsonMapper.builder().build();

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void openAlexRebuildsTheAbstractAndSkipsMetadataOnlyAndRetractedWorks() {
        String reply = """
                {"results":[
                 {"id":"https://openalex.org/W1","doi":"https://doi.org/10.1/abc","display_name":"Ice density",
                  "publication_date":"2020-05-01","type":"article","is_retracted":false,
                  "abstract_inverted_index":{"Ice":[0],"floats":[1],"on":[2],"water.":[3]},
                  "primary_location":{"source":{"display_name":"Journal of Ice","type":"journal"}},
                  "authorships":[{"author":{"display_name":"A. Author"}}]},
                 {"id":"https://openalex.org/W2","display_name":"No abstract","type":"article",
                  "abstract_inverted_index":null,"primary_location":{"source":{"type":"journal"}}},
                 {"id":"https://openalex.org/W3","display_name":"Retracted","type":"article","is_retracted":true,
                  "abstract_inverted_index":{"x":[0]},"primary_location":{"source":{"type":"journal"}}},
                 {"id":"https://openalex.org/W4","display_name":"Preprint","type":"preprint",
                  "abstract_inverted_index":{"Text":[0]},"primary_location":{"source":{"type":"repository"}}}
                ]}""";
        var found = new ResearchSources.OpenAlex(json, null).parse(bytes(reply));
        assertThat(found).extracting(ResearchSources.Found::title).containsExactly("Ice density", "Preprint");
        var first = found.get(0);
        assertThat(first.body()).isEqualTo("Ice floats on water.");
        assertThat(first.tier()).isEqualTo("PEER_REVIEWED");
        assertThat(first.url()).isEqualTo("https://doi.org/10.1/abc");
        assertThat(first.publisher()).isEqualTo("Journal of Ice");
        assertThat(first.publishedOn()).isEqualTo("2020-05-01");
        assertThat(found.get(1).tier()).isEqualTo("PREPRINT");
        assertThat(new ResearchSources.OpenAlex(json, "k").search(List.of("ice", "density"), 5).toString())
                .startsWith("https://api.openalex.org/works?search=ice+density").contains("api_key=k");
        assertThat(new ResearchSources.OpenAlex(json, "").search(List.of("ice"), 5).toString())
                .doesNotContain("api_key");
    }

    @Test
    void crossrefStripsMarkupAndNeedsAnAbstract() {
        String reply = """
                {"message":{"items":[
                 {"DOI":"10.2/xyz","title":["Water anomaly"],"type":"journal-article",
                  "abstract":"<jats:p>Water is densest at 4 &amp;deg;C.</jats:p>","container-title":["Phys Rev"],
                  "published":{"date-parts":[[2019,3,2]]},"author":[{"given":"B","family":"Writer"}]},
                 {"DOI":"10.2/none","title":["Only metadata"],"type":"journal-article"},
                 {"DOI":"10.2/ret","title":["Retraction notice"],"type":"journal-article","abstract":"x"}
                ]}}""";
        var found = new ResearchSources.Crossref(json).parse(bytes(reply));
        assertThat(found).hasSize(1);
        assertThat(found.get(0).body()).isEqualTo("Water is densest at 4 &deg;C.");
        assertThat(found.get(0).url()).isEqualTo("https://doi.org/10.2/xyz");
        assertThat(found.get(0).publishedOn()).isEqualTo("2019-03-02");
        assertThat(new ResearchSources.Crossref(json).search(List.of("ice"), 5).toString())
                .doesNotContain("mailto");
    }

    @Test
    void arxivIsAPreprintAndExternalEntitiesAreRefused() throws IOException {
        String atom = """
                <?xml version="1.0" encoding="UTF-8"?>
                <feed xmlns="http://www.w3.org/2005/Atom">
                 <entry><id>http://arxiv.org/abs/2101.00001v1</id><title>Ice  phases</title>
                  <summary>  Ice has many
                   phases. </summary><published>2021-01-01T00:00:00Z</published>
                  <author><name>C. Person</name></author></entry>
                 <entry><id>http://arxiv.org/abs/2101.00002v1</id><title>Empty</title><summary> </summary></entry>
                </feed>""";
        var found = new ResearchSources.Arxiv().parse(bytes(atom));
        assertThat(found).hasSize(1);
        assertThat(found.get(0).tier()).isEqualTo("PREPRINT");
        assertThat(found.get(0).body()).isEqualTo("Ice has many phases.");
        assertThat(found.get(0).title()).isEqualTo("Ice phases");
        assertThat(found.get(0).url()).isEqualTo("https://arxiv.org/abs/2101.00001v1");

        String xxe = """
                <?xml version="1.0"?>
                <!DOCTYPE feed [<!ENTITY x SYSTEM "file:///etc/passwd">]>
                <feed xmlns="http://www.w3.org/2005/Atom"><entry><summary>&x;</summary></entry></feed>""";
        assertThatThrownBy(() -> new ResearchSources.Arxiv().parse(bytes(xxe))).isInstanceOf(IOException.class);
    }

    @Test
    void wikipediaIsReferenceText() {
        String reply = """
                {"query":{"pages":[
                 {"pageid":1,"title":"Ice","fullurl":"https://en.wikipedia.org/wiki/Ice","extract":"Ice is frozen water."},
                 {"pageid":2,"title":"Elsewhere","fullurl":"https://evil.example.com/wiki","extract":"x"}
                ]}}""";
        var found = new ResearchSources.Wikipedia(json).parse(bytes(reply));
        assertThat(found).hasSize(1);
        assertThat(found.get(0).tier()).isEqualTo("REFERENCE");
        assertThat(found.get(0).license()).isEqualTo("CC BY-SA 4.0");
    }

    @Test
    void searchWordsRelevanceAndExcerptsAreDeterministic() {
        assertThat(EvidenceText.words("Why is ice less dense than liquid water?"))
                .containsExactly("ice", "less", "dense", "liquid", "water");
        assertThat(EvidenceText.words("얼음은 왜 물에 뜰까?")).isEmpty();
        assertThat(EvidenceText.relevant(List.of("ice", "dense"), "Ice", "Ice is less dense than water")).isTrue();
        assertThat(EvidenceText.relevant(List.of("ice", "dense"), "Rocks", "Basalt is heavy")).isFalse();

        String sentence = "Water near freezing is less dense than at four degrees. ";
        String body = "Unrelated filler text about rocks and stones here. ".repeat(40) + sentence
                + "More filler about volcanoes and mountains. ".repeat(40);
        var spans = EvidenceText.excerpts(body, List.of("water", "dense", "freezing"));
        assertThat(spans).isNotEmpty().hasSizeLessThanOrEqualTo(EvidenceText.EXCERPTS_PER_DOCUMENT);
        for (var span : spans) {
            assertThat(span.end() - span.start()).isLessThanOrEqualTo(EvidenceText.EXCERPT_CHARS);
        }
        assertThat(body.substring(spans.get(0).start(), spans.get(0).end())
                + body.substring(spans.get(spans.size() - 1).start(), spans.get(spans.size() - 1).end()))
                .contains(sentence.strip());
        assertThat(EvidenceText.excerpts(body, List.of("water", "dense", "freezing"))).isEqualTo(spans);
        assertThat(EvidenceText.excerpts("Short abstract.", List.of("x"))).containsExactly(
                new EvidenceText.Span(0, 15));
    }

    @Test
    void textIsCleanedAndCapped() {
        assertThat(ResearchSources.clean("<p>a</p>\n\n b &amp; c")).isEqualTo("a b & c");
        assertThat(ResearchSources.clean("x. ".repeat(40_000)).length())
                .isLessThanOrEqualTo(ResearchSources.MAX_BODY_CHARS);
    }
}
