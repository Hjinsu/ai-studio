package com.aistudio.production.research;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.aistudio.production.discovery.persistence.ProductionDiscoveryMapper;
import com.aistudio.production.research.ResearchSources.Provider;

import tools.jackson.databind.json.JsonMapper;

/**
 * Automatic research collection (V2-05C), off unless {@code ai-studio.production.research.collection.enabled}.
 * Only the free structured APIs are available; no paid search API, AI web tool or extra Worker permission exists.
 * Requests in the outside world carry a project User-Agent and, if configured, a project page URL; never a
 * personal e-mail address. Wikipedia needs that page (Wikimedia's User-Agent policy) and stays off without it.
 */
@Configuration(proxyBeanMethods = false)
class ResearchConfiguration {
    static final String PREFIX = "ai-studio.production.research.";

    @Bean
    @ConditionalOnProperty(name = PREFIX + "collection.enabled", havingValue = "true")
    EvidenceCollector evidenceCollector(ResearchEvidenceMapper mapper, ResearchEvidence evidence,
            ProductionDiscoveryMapper discovery, PlatformTransactionManager transactions, JsonMapper json,
            @Value("${" + PREFIX + "user-agent:AI-Studio-ResearchCollector/1.0}") String agent,
            @Value("${" + PREFIX + "contact-url:}") String contactUrl,
            @Value("${" + PREFIX + "sources:OPENALEX,CROSSREF,ARXIV}") String sourceList,
            @Value("${" + PREFIX + "openalex.api-key:}") String openAlexKey) {
        Set<Provider> providers = providers(sourceList);
        String contact = contactUrl == null ? "" : contactUrl.strip();
        if (!contact.isEmpty() && (!contact.startsWith("https://") || contact.contains("@")
                || contact.chars().anyMatch(c -> c <= 0x20 || c > 0x7e))) {
            throw new IllegalStateException(PREFIX + "contact-url must be an https project page without e-mail");
        }
        if (providers.contains(Provider.WIKIPEDIA) && contact.isEmpty()) {
            throw new IllegalStateException("Wikipedia needs " + PREFIX + "contact-url (Wikimedia User-Agent policy)");
        }
        List<ResearchSources.Source> sources = new ArrayList<>();
        for (Provider provider : providers) {
            sources.add(switch (provider) {
                case OPENALEX -> new ResearchSources.OpenAlex(json, openAlexKey);
                case CROSSREF -> new ResearchSources.Crossref(json);
                case ARXIV -> new ResearchSources.Arxiv();
                case WIKIPEDIA -> new ResearchSources.Wikipedia(json);
            });
        }
        Set<String> hosts = new LinkedHashSet<>();
        sources.forEach(source -> hosts.add(source.host()));
        String userAgent = agent.strip() + (contact.isEmpty() ? "" : " (+" + contact + ")");
        ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "research-evidence");
            thread.setDaemon(true);
            return thread;
        });
        return new EvidenceCollector(mapper, evidence, discovery, new TransactionTemplate(transactions),
                SafeHttp.network(hosts, userAgent, Clock.systemUTC()), sources, Clock.systemUTC(),
                duration -> Thread.sleep(duration), json, executor);
    }

    static Set<Provider> providers(String list) {
        Set<Provider> providers = new LinkedHashSet<>();
        for (String name : list.split(",")) {
            if (!name.isBlank()) {
                providers.add(Provider.valueOf(name.strip().toUpperCase(Locale.ROOT)));
            }
        }
        if (providers.isEmpty()) {
            throw new IllegalStateException(PREFIX + "sources must name at least one source");
        }
        return providers;
    }
}
