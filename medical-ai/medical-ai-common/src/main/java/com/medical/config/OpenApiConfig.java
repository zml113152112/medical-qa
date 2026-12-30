package com.medical.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Springdoc OpenAPI 文档配置。
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI medicalQaOpenAPI() {
        return new OpenAPI().info(new Info()
                .title("医疗健康知识问答 API")
                .description("医疗健康知识科普问答系统后端接口，统一前缀 /api/v1；当前为多模块微服务实现"
                        + "（网关统一鉴权、RAG 混合检索、会话持久化、知识库三态审核与发布）。")
                .version("V5.0 (Microservice)")
                .contact(new Contact().name("Medical QA Team")));
    }
}
