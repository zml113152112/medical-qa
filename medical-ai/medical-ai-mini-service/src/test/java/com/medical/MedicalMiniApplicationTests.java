package com.medical;

import com.medical.ai.ModelProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** 小程序服务 Spring 上下文启动测试（H2 + 内存会话 + Stub 召回）。 */
@SpringBootTest
@ActiveProfiles("test")
class MedicalMiniApplicationTests {

    @Autowired
    private ModelProvider modelProvider;

    @Test
    void contextLoadsWithMockModelProvider() {
        assertNotNull(modelProvider);
        assertEquals("mock", modelProvider.getProviderName());
    }
}
