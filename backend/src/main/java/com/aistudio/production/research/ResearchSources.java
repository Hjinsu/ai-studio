package com.aistudio.production.research;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Free, structured scholarly and reference APIs (V2-05C, approved 2026-12-08). Each adapter builds one search URL
 * and parses the reply into documents; nothing here touches the network itself. Only entries that carry a real
 * abstract or extract become documents: metadata alone (title, DOI, URL) is never evidence.
 */
final class ResearchSources {
    static final int MAX_BODY_CHARS = 64 * 1024;
    static final Set<String> JSON = Set.of("application/json");
    static final Set<String> ATOM = Set.of("application/atom+xml", "application/xml", "text/xml");
    private static final Pattern TAG = Pattern.compile("<[^>]{0,500}>");
    private static final Pattern SPACE = Pattern.compile("\\s+");

    private ResearchSources() {}

    enum Provider { OPENALEX, CROSSREF, ARXIV, WIKIPEDIA }

    /** One parsed entry; {@code rawSha256} is the SHA-256 of the whole reply it came from (set by the caller). */
    record Found(Provider provider, String kind, String tier, String url, String title, String publisher,
            String authors, String publishedOn, String license, String externalId, String body, String rawSha256) {
        Found(Provider provider, String kind, String tier, String url, String title, String publisher,
                String authors, String publishedOn, String license, String externalId, String body) {
            this(provider, kind, tier, url, title, publisher, authors, publishedOn, license, externalId, body, null);
        }
    }

    interface Source {
        Provider provider();

        String host();

        Set<String> mediaTypes();

        URI search(List<String> words, int max);

        List<Found> parse(byte[] body) throws IOException;
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /** Collapses white space, removes markup and caps the length; the result is the text that is hashed. */
    static String clean(String value) {
        if (value == null) {
            return "";
        }
        String text = Normalizer.normalize(value, Normalizer.Form.NFC);
        text = TAG.matcher(text).replaceAll(" ");
        text = text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&amp;", "&");
        text = SPACE.matcher(text).replaceAll(" ").strip();
        if (text.length() > MAX_BODY_CHARS) {
            text = text.substring(0, MAX_BODY_CHARS);
            int end = text.lastIndexOf(". ");
            if (end > MAX_BODY_CHARS / 2) {
                text = text.substring(0, end + 1);
            }
        }
        return text;
    }

    private static String date(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String day = value.strip();
        if (day.length() >= 10 && day.substring(0, 10).matches("\\d{4}-\\d{2}-\\d{2}")) {
            return day.substring(0, 10);
        }
        return day.matches("\\d{4}") ? day : null;
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return null;
        }
        String text = clean(value);
        return text.length() <= max ? text : text.substring(0, max);
    }

    private static String authors(List<String> names) {
        List<String> kept = names.stream().filter(name -> name != null && !name.isBlank()).limit(6).toList();
        if (kept.isEmpty()) {
            return null;
        }
        String joined = String.join(", ", kept) + (names.size() > kept.size() ? " et al." : "");
        return limit(joined, 1000);
    }

    /** OpenAlex works search. Data is CC0; abstracts come as an inverted index and keep the publisher's rights. */
    static final class OpenAlex implements Source {
        private final JsonMapper json;
        private final String apiKey;

        OpenAlex(JsonMapper json, String apiKey) {
            this.json = json;
            this.apiKey = apiKey == null || apiKey.isBlank() ? null : apiKey.strip();
        }

        @Override
        public Provider provider() {
            return Provider.OPENALEX;
        }

        @Override
        public String host() {
            return "api.openalex.org";
        }

        @Override
        public Set<String> mediaTypes() {
            return JSON;
        }

        @Override
        public URI search(List<String> words, int max) {
            String url = "https://api.openalex.org/works?search=" + encode(String.join(" ", words))
                    + "&filter=" + encode("has_abstract:true,is_retracted:false")
                    + "&per-page=" + max
                    + "&select=" + encode("id,doi,display_name,publication_date,abstract_inverted_index,"
                            + "primary_location,authorships,is_retracted,type");
            return URI.create(apiKey == null ? url : url + "&api_key=" + encode(apiKey));
        }

        @Override
        public List<Found> parse(byte[] body) {
            List<Found> found = new ArrayList<>();
            for (JsonNode work : json.readTree(body).path("results")) {
                if (work.path("is_retracted").asBoolean(false)) {
                    continue;
                }
                String text = clean(abstractText(work.path("abstract_inverted_index")));
                String title = limit(work.path("display_name").asString(""), 1000);
                String id = work.path("id").asString("");
                if (text.isEmpty() || title == null || title.isEmpty() || !id.startsWith("https://openalex.org/")) {
                    continue;
                }
                String doi = work.path("doi").asString("");
                JsonNode source = work.path("primary_location").path("source");
                String sourceType = source.path("type").asString("");
                String type = work.path("type").asString("");
                String tier = switch (type) {
                    case "article", "review", "letter" -> sourceType.equals("journal") ? "PEER_REVIEWED"
                            : sourceType.equals("repository") ? "PREPRINT" : "OTHER";
                    case "preprint" -> "PREPRINT";
                    default -> "OTHER";
                };
                List<String> names = new ArrayList<>();
                for (JsonNode authorship : work.path("authorships")) {
                    names.add(authorship.path("author").path("display_name").asString(""));
                }
                String publisher = source.path("display_name").asString("");
                found.add(new Found(Provider.OPENALEX, "ABSTRACT", tier,
                        doi.startsWith("https://doi.org/") ? doi : id, title,
                        limit(publisher.isBlank() ? "OpenAlex" : publisher, 500), authors(names),
                        date(work.path("publication_date").asString("")),
                        "OpenAlex metadata CC0; abstract rights remain with the publisher",
                        id.substring("https://openalex.org/".length()), text));
            }
            return found;
        }

        static String abstractText(JsonNode index) {
            if (index == null || !index.isObject()) {
                return "";
            }
            TreeMap<Integer, String> words = new TreeMap<>();
            for (Map.Entry<String, JsonNode> entry : index.properties()) {
                for (JsonNode position : entry.getValue()) {
                    int at = position.asInt(-1);
                    if (at >= 0 && at < 20_000) {
                        words.put(at, entry.getKey());
                    }
                }
            }
            return String.join(" ", words.values());
        }
    }

    /** Crossref public pool, without a contact address. Some abstracts are under the publisher's copyright. */
    static final class Crossref implements Source {
        private final JsonMapper json;

        Crossref(JsonMapper json) {
            this.json = json;
        }

        @Override
        public Provider provider() {
            return Provider.CROSSREF;
        }

        @Override
        public String host() {
            return "api.crossref.org";
        }

        @Override
        public Set<String> mediaTypes() {
            return JSON;
        }

        @Override
        public URI search(List<String> words, int max) {
            return URI.create("https://api.crossref.org/works?query=" + encode(String.join(" ", words))
                    + "&rows=" + max + "&filter=" + encode("has-abstract:true,type:journal-article")
                    + "&select=" + encode("DOI,title,abstract,container-title,publisher,published,author,type,"
                            + "license"));
        }

        @Override
        public List<Found> parse(byte[] body) {
            List<Found> found = new ArrayList<>();
            for (JsonNode item : json.readTree(body).path("message").path("items")) {
                String doi = item.path("DOI").asString("");
                String title = limit(item.path("title").path(0).asString(""), 1000);
                String text = clean(item.path("abstract").asString(""));
                if (doi.isBlank() || title == null || title.isEmpty() || text.isEmpty()
                        || title.toLowerCase(Locale.ROOT).startsWith("retract")
                        || !"journal-article".equals(item.path("type").asString(""))) {
                    continue;
                }
                List<String> names = new ArrayList<>();
                for (JsonNode author : item.path("author")) {
                    String given = author.path("given").asString("");
                    String family = author.path("family").asString("");
                    names.add((given + " " + family).strip());
                }
                JsonNode parts = item.path("published").path("date-parts").path(0);
                String published = null;
                if (parts.size() >= 1 && parts.path(0).isNumber()) {
                    published = parts.size() >= 3
                            ? String.format(Locale.ROOT, "%04d-%02d-%02d", parts.path(0).asInt(),
                                    parts.path(1).asInt(), parts.path(2).asInt())
                            : String.format(Locale.ROOT, "%04d", parts.path(0).asInt());
                }
                String journal = item.path("container-title").path(0).asString("");
                String publisher = journal.isBlank() ? item.path("publisher").asString("Crossref") : journal;
                String license = item.path("license").path(0).path("URL").asString("");
                found.add(new Found(Provider.CROSSREF, "ABSTRACT", "PEER_REVIEWED",
                        "https://doi.org/" + doi.strip(), title, limit(publisher, 500), authors(names), published,
                        limit(license.isBlank() ? "Crossref metadata; abstract rights remain with the publisher"
                                : license, 200), limit("doi:" + doi.strip(), 200), text));
            }
            return found;
        }
    }

    /** arXiv API (Atom). Metadata is CC0; entries are preprints that were not peer reviewed. */
    static final class Arxiv implements Source {
        @Override
        public Provider provider() {
            return Provider.ARXIV;
        }

        @Override
        public String host() {
            return "export.arxiv.org";
        }

        @Override
        public Set<String> mediaTypes() {
            return ATOM;
        }

        @Override
        public URI search(List<String> words, int max) {
            String query = String.join(" AND ", words.stream().map(word -> "all:" + word).toList());
            return URI.create("https://export.arxiv.org/api/query?search_query=" + encode(query)
                    + "&start=0&max_results=" + max);
        }

        @Override
        public List<Found> parse(byte[] body) throws IOException {
            org.w3c.dom.Document document;
            try {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
                factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
                factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
                factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
                factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
                factory.setXIncludeAware(false);
                factory.setExpandEntityReferences(false);
                factory.setNamespaceAware(true);
                document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(body));
            } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException e) {
                throw new IOException("Invalid arXiv response", e);
            }
            List<Found> found = new ArrayList<>();
            NodeList entries = document.getElementsByTagNameNS("*", "entry");
            for (int i = 0; i < entries.getLength(); i++) {
                Element entry = (Element) entries.item(i);
                String id = child(entry, "id");
                String title = limit(child(entry, "title"), 1000);
                String text = clean(child(entry, "summary"));
                if (!id.startsWith("http://arxiv.org/abs/") && !id.startsWith("https://arxiv.org/abs/")
                        || title == null || title.isEmpty() || text.isEmpty()) {
                    continue;
                }
                String arxivId = id.substring(id.indexOf("/abs/") + 5);
                List<String> names = new ArrayList<>();
                NodeList authors = entry.getElementsByTagNameNS("*", "author");
                for (int a = 0; a < authors.getLength(); a++) {
                    names.add(child((Element) authors.item(a), "name"));
                }
                found.add(new Found(Provider.ARXIV, "ABSTRACT", "PREPRINT", "https://arxiv.org/abs/" + arxivId,
                        title, "arXiv", authors(names), date(child(entry, "published")),
                        "arXiv metadata CC0 1.0", limit("arXiv:" + arxivId, 200), text));
            }
            return found;
        }

        private static String child(Element parent, String name) {
            NodeList nodes = parent.getChildNodes();
            for (int i = 0; i < nodes.getLength(); i++) {
                Node node = nodes.item(i);
                if (node.getNodeType() == Node.ELEMENT_NODE && name.equals(node.getLocalName())) {
                    return node.getTextContent() == null ? "" : node.getTextContent().strip();
                }
            }
            return "";
        }
    }

    /** English Wikipedia plain-text intro extracts (CC BY-SA 4.0). Reference tier: basic concepts only. */
    static final class Wikipedia implements Source {
        private final JsonMapper json;

        Wikipedia(JsonMapper json) {
            this.json = json;
        }

        @Override
        public Provider provider() {
            return Provider.WIKIPEDIA;
        }

        @Override
        public String host() {
            return "en.wikipedia.org";
        }

        @Override
        public Set<String> mediaTypes() {
            return JSON;
        }

        @Override
        public URI search(List<String> words, int max) {
            return URI.create("https://en.wikipedia.org/w/api.php?action=query&format=json&formatversion=2"
                    + "&generator=search&gsrnamespace=0&gsrlimit=" + max + "&gsrsearch="
                    + encode(String.join(" ", words)) + "&prop=" + encode("extracts|info")
                    + "&exintro=1&explaintext=1&exlimit=" + max + "&inprop=url&redirects=1");
        }

        @Override
        public List<Found> parse(byte[] body) {
            List<Found> found = new ArrayList<>();
            for (JsonNode page : json.readTree(body).path("query").path("pages")) {
                String url = page.path("fullurl").asString("");
                String title = limit(page.path("title").asString(""), 1000);
                String text = clean(page.path("extract").asString(""));
                if (!url.startsWith("https://en.wikipedia.org/wiki/") || title == null || title.isEmpty()
                        || text.isEmpty() || page.has("missing")) {
                    continue;
                }
                found.add(new Found(Provider.WIKIPEDIA, "ARTICLE_TEXT", "REFERENCE", url, title, "Wikipedia",
                        null, null, "CC BY-SA 4.0", limit("enwiki:" + page.path("pageid").asLong(), 200), text));
            }
            return found;
        }
    }
}
