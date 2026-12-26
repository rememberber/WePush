package com.fangxuele.wepush.next.service.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;

final class SystemOperationsServiceTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void selectsNewestStableNextReleaseAndIgnoresClassicDraftsAndPrereleases() throws Exception {
        var selected = SystemOperationsService.selectNextStableRelease(json.readTree("""
                [
                  {"tag_name":"v3.0.0","html_url":"https://example/classic"},
                  {"tag_name":"next-v1.2.0","draft":true},
                  {"tag_name":"next-v9.0.0-rc.1"},
                  {"tag_name":"next-v99.bad.1"},
                  {"tag_name":"next-v1.1.1","prerelease":true},
                  {"tag_name":"next-v1.0.0","html_url":"https://example/1.0.0"},
                  {"tag_name":"next-v1.1.0","html_url":"https://example/1.1.0"}
                ]
                """));

        assertEquals("next-v1.1.0", selected.path("tag_name").asText());
        assertEquals("https://example/1.1.0", selected.path("html_url").asText());
    }

    @Test
    void comparesNumericVersionsAndPromotesPreviewWithoutDowngrade() {
        assertTrue(SystemOperationsService.isNewer("1.10.0", "1.9.99"));
        assertTrue(SystemOperationsService.isNewer("1.3.2", "1.3.2-rc.1"));
        assertFalse(SystemOperationsService.isNewer("1.3.2", "1.3.2"));
        assertFalse(SystemOperationsService.isNewer("1.3.2", "1.4.0"));
        assertFalse(SystemOperationsService.isNewer("invalid", "1.3.2"));
        assertTrue(SystemOperationsService.isNewer("999999999999.0.0", "1.0.0"));
    }

    @Test
    void returnsMissingNodeWhenNoStableNextReleaseExists() throws Exception {
        var selected = SystemOperationsService.selectNextStableRelease(json.readTree("""
                [{"tag_name":"v3.0.0"},{"tag_name":"next-v1.2.0","prerelease":true}]
                """));

        assertTrue(selected.isMissingNode());
    }
}
