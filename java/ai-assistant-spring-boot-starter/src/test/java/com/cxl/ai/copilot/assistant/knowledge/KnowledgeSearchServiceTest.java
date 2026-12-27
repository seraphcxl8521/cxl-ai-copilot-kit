package com.cxl.ai.copilot.assistant.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.cxl.ai.copilot.assistant.KnowledgeTestFixtures;
import com.cxl.ai.copilot.assistant.autoconfigure.AiAssistantProperties;
import com.cxl.ai.copilot.core.principal.PrincipalContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnowledgeSearchServiceTest {

    private KnowledgeSearchService service;

    @BeforeEach
    void setUp(@TempDir Path tempDir) throws Exception {
        ObjectMapper objectMapper = new ObjectMapper();
        KnowledgeTestFixtures.writeBundle(tempDir, objectMapper);
        AiAssistantProperties properties = new AiAssistantProperties();
        properties.setKnowledgeDir(tempDir.toString());
        service = new KnowledgeSearchService(new KnowledgeBundleLoader(objectMapper, properties));
    }

    private PrincipalContext principal(String audience, Set<String> authorities, boolean superScope) {
        return new PrincipalContext("t1", "u1", audience, authorities, Map.of(), superScope,
                PrincipalContext.ActorType.HUMAN);
    }

    @Test
    void bm25SearchRanksMatchingChunkFirstAndRespectsAudienceIsolation() {
        PrincipalContext tenant = principal("TENANT", Set.of("ORDER_VIEW"), false);
        List<KnowledgeModels.SearchHit> tenantHits = service.searchTop(tenant, "创建订单", null, 5);
        assertEquals(2, tenantHits.size());
        assertEquals("orders", tenantHits.get(0).chunk().docId());
        assertTrue(tenantHits.get(0).score() > 0);
        assertTrue(tenantHits.stream().allMatch(hit -> "TENANT".equals(hit.chunk().audience().get(0))));
        assertEquals(0, tenantHits.stream().filter(hit -> hit.chunk().docId().equals("warehouse")).count());

        PrincipalContext distributor = principal("DISTRIBUTOR", Set.of("WAREHOUSE_VIEW"), false);
        List<KnowledgeModels.SearchHit> distributorHits = service.searchTop(distributor, "入库", null, 5);
        assertEquals(1, distributorHits.size());
        assertEquals("warehouse", distributorHits.get(0).chunk().docId());
        assertEquals(0, service.searchTop(distributor, "创建订单", null, 5).size());

        PrincipalContext anonymous = principal("TENANT", Set.of(), false);
        assertNull(service.findSection(anonymous, "warehouse", "section-1"));
        assertNotNull(service.findSection(anonymous, "orders", "section-1"));
    }

    @Test
    void routesAreFilteredByAuthoritiesAndAudience() {
        PrincipalContext tenant = principal("TENANT", Set.of("ORDER_VIEW"), false);
        assertEquals(List.of("/orders", "/public"),
                service.permittedRoutes(tenant).stream().map(KnowledgeModels.Route::path).toList());

        PrincipalContext noAuth = principal("TENANT", Set.of(), false);
        assertEquals(List.of("/public"),
                service.permittedRoutes(noAuth).stream().map(KnowledgeModels.Route::path).toList());

        PrincipalContext distributor = principal("DISTRIBUTOR", Set.of("WAREHOUSE_VIEW"), false);
        assertEquals(List.of("/public", "/warehouse"),
                service.permittedRoutes(distributor).stream().map(KnowledgeModels.Route::path).toList());

        PrincipalContext superScope = principal("TENANT", Set.of(), true);
        assertEquals(List.of("/orders", "/public", "/warehouse"),
                service.permittedRoutes(superScope).stream().map(KnowledgeModels.Route::path).toList());

        assertEquals("orders", service.moduleFromPath(tenant, "/orders/detail"));
        assertEquals("/orders", service.routeForPath(tenant, "/orders/detail").path());
    }

    @Test
    void guardUnsupportedGlossaryAndPermissionsLookups() {
        KnowledgeModels.SearchHit guard = service.bestGuardMatch("金额审核不通过怎么办");
        assertNotNull(guard);
        assertTrue(guard.chunk().content().contains("金额填写有误"));

        KnowledgeModels.UnsupportedItem unsupported = service.matchUnsupported("可以批量导入历史订单吗");
        assertNotNull(unsupported);
        assertEquals("unsupported-1", unsupported.id());

        List<KnowledgeModels.GlossaryTerm> glossary = service.lookupGlossary("订单");
        assertEquals(1, glossary.size());
        assertEquals("Order", glossary.get(0).english());

        PrincipalContext tenant = principal("TENANT", Set.of("ORDER_VIEW"), false);
        assertEquals(1, service.lookupPermittedRoutes(tenant, "订单", 5).size());
        assertEquals(0, service.lookupPermittedRoutes(tenant, "仓储", 5).size());
    }

    @Test
    void bm25RanksRepeatedKeywordChunkHigherThanSingleMentionChunk() {
        PrincipalContext tenant = principal("TENANT", Set.of("ORDER_VIEW"), false);
        List<KnowledgeModels.SearchHit> hits = service.searchTop(tenant, "订单", null, 5);
        assertTrue(hits.size() >= 2);
        assertEquals("orders", hits.get(0).chunk().docId());
        assertTrue(hits.get(0).score() >= hits.get(1).score());
    }
}
