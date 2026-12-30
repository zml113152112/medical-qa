package com.medical.config;

import org.apache.dubbo.config.spring.context.annotation.EnableDubbo;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

/**
 * 小程序服务 Dubbo 消费端装配（mini-service 侧）。
 *
 * <p>开启 {@code @EnableDubbo} 以启用 {@code @DubboReference} 注解处理器（本服务不暴露
 * {@code @DubboService}，无需扫描实现包）。单元测试通过 {@code medical.dubbo.enabled=false}
 * 与 {@code dubbo.enabled=false} 关闭 Dubbo，此时 {@code medical.knowledge.client=stub}
 * 生效，不创建 Dubbo 引用代理。</p>
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "medical.dubbo.enabled", havingValue = "true", matchIfMissing = true)
@EnableDubbo
public class DubboConsumerConfig {
}
