package com.medical.service;

import com.medical.config.KnowledgeProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 校验 application.yml 中中文白名单与别名规则可被 Spring Boot 正确绑定（回归：Map 绑定会丢失中文键）。 */
@SpringBootTest
@ActiveProfiles("test")
class TagGovernanceBindingTest {

    @Autowired
    private KnowledgeProperties props;

    @Test
    void bindsChineseWhitelistAndAliasRules() {
        KnowledgeProperties.TagGovernance g = props.getTagGovernance();
        assertTrue(g.isEnabled());
        assertTrue(g.isWhitelistEnabled());
        assertEquals(8, g.getMaxPerDocument());
        assertTrue(g.getWhitelist().size() >= 80, "白名单应包含已收录主题，实际 " + g.getWhitelist().size());
        assertTrue(g.getWhitelist().contains("儿童用药"));
        assertTrue(g.getWhitelist().contains("WHO EMLc 2025"));
        assertTrue(g.getAliasRules().contains("儿童药=儿童用药"), "中文别名规则应可绑定");
        assertTrue(g.getAliasRules().contains("抗真菌药=抗真菌"));
        assertEquals(14, g.getAliasRules().size());
    }
}
