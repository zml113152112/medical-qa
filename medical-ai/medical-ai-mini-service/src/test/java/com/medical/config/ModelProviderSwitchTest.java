package com.medical.config;

import com.medical.ai.MockModelProvider;
import com.medical.ai.ModelProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证"通过配置文件选择模型、切换模型不修改问答业务层代码"。
 */
class ModelProviderSwitchTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(ProviderTestConfiguration.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AiProperties.class)
    @Import(MockModelProvider.class)
    static class ProviderTestConfiguration {
    }

    @Test
    void defaultConfigurationShouldUseMockProvider() {
        contextRunner.run(context -> {
            ModelProvider provider = context.getBean(ModelProvider.class);
            assertEquals("mock", provider.getProviderName());
            assertTrue(context.getBean(AiProperties.class).getProvider().equals("mock"));
        });
    }

    @Test
    void switchingProviderShouldOnlyChangeConfiguration() {
        contextRunner.withPropertyValues("medical.ai.provider=deepseek")
                .run(context -> assertTrue(context.getBeansOfType(ModelProvider.class).isEmpty(),
                        "切换为尚未实现的供应商时不应加载 Mock 实现"));
    }
}
