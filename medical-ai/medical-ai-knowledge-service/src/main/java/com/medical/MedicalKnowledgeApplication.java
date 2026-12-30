package com.medical;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 知识库服务启动类（medical-qa-knowledge-service，端口 8083）。
 *
 * <p>负责知识库域全部能力：分类/标签/文档/版本/审核/切片/解析任务/向量化/Embedding 与混合检索，
 * 并对外提供 {@code /api/v1/knowledge/**}（含 C 端公开只读接口）；跨模块召回通过 Dubbo
 * （{@code KnowledgeRetrievalDubboService}，契约在 medical-ai-dubbo）暴露给 mini-service，
 * 不再提供 HTTP 内部接口。</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan("com.medical.mapper")
public class MedicalKnowledgeApplication {

    public static void main(String[] args) {
        SpringApplication.run(MedicalKnowledgeApplication.class, args);
    }
}
