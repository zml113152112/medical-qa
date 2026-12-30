package com.medical;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 小程序服务启动类（medical-qa-mini-service，端口 8082）。
 *
 * <p>只提供 C 端所需能力：AI 问答 /api/v1/ai/chat、会话历史 /history、/session/{id}、
 * 用户反馈提交 /api/v1/ai/feedback。问答时的知识召回通过 Dubbo 调用
 * knowledge-service（KnowledgeRetrievalDubboService，契约在 medical-ai-dubbo），
 * Prompt、LLM 调用、医疗安全审核、会话落库留在本服务。</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@MapperScan("com.medical.mapper")
public class MedicalMiniApplication {

    public static void main(String[] args) {
        SpringApplication.run(MedicalMiniApplication.class, args);
    }
}
