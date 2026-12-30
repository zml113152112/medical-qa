package com.medical.config;

import org.apache.dubbo.config.spring.context.annotation.EnableDubbo;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

/**
 * 知识库服务 Dubbo 提供方装配（knowledge-service 侧）。
 *
 * <p>开启 {@code @EnableDubbo} 并仅扫描 {@code com.medical.dubbo.provider} 下的
 * {@code @DubboService} 实现类；应用启动类本身不标注 {@code @EnableDubbo}，
 * 这样单元测试通过 {@code medical.dubbo.enabled=false}（且 {@code dubbo.enabled=false}）
 * 即可完全不启动 Dubbo、不连接注册中心、不监听 RPC 端口。</p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "medical.dubbo.enabled", havingValue = "true", matchIfMissing = true)
@EnableDubbo(scanBasePackages = "com.medical.dubbo.provider")
public class DubboProviderConfig {
}
