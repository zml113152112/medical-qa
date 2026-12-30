package com.medical.dubbo.api;

import com.medical.ai.KnowledgeCandidate;

import java.util.List;

/**
 * 知识库 RAG 召回 Dubbo 契约（集中维护于 {@code medical-ai-dubbo} 模块）。
 *
 * <table>
 *   <caption>调用关系</caption>
 *   <tr><th>角色</th><th>服务</th><th>实现/调用位置</th></tr>
 *   <tr><td>Provider</td><td>medical-qa-knowledge-service（8083 / Dubbo 20883）</td>
 *       <td>{@code com.medical.dubbo.provider.KnowledgeRetrievalDubboServiceImpl}</td></tr>
 *   <tr><td>Consumer</td><td>medical-qa-mini-service（8082 / Dubbo 20882）</td>
 *       <td>{@code com.medical.client.DubboKnowledgeRetrievalClient}</td></tr>
 * </table>
 *
 * <p>版本、分组与超时统一取自 {@link com.medical.dubbo.constant.DubboConstants}，
 * provider 与 consumer 两侧的 {@code version}/{@code group} 必须一致（Nacos 注册中心按
 * {@code providers:接口:版本:分组} 发布与订阅）。</p>
 */
public interface KnowledgeRetrievalDubboService {

    /**
     * 召回 + 重排，返回相关性最高的 topK 个已审核知识片段。
     *
     * @param question 已脱敏的用户问题；为空时返回空列表
     * @param topK     需要的上下文片段数（≤0 时按默认 3 处理，最大 10）
     * @return 已过白名单视图过滤并重排的片段，永不为 {@code null}
     */
    List<KnowledgeCandidate> retrieve(String question, int topK);

    /**
     * 维护探活：返回 provider 应用名与契约版本，便于在消费端日志/排查中确认连通性。
     *
     * @return 例如 {@code medical-qa-knowledge-service/dubbo/1.0.0}
     */
    String ping();
}
