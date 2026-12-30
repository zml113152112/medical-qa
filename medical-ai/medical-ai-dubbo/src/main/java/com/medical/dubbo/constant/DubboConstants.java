package com.medical.dubbo.constant;

/**
 * Dubbo 跨模块调用常量（统一维护入口）。
 *
 * <p>修改接口签名、返回结构或序列化字段时，必须递增 {@link #KNOWLEDGE_RETRIEVAL_VERSION}，
 * 并同步 provider（knowledge-service）与 consumer（mini-service）的 Nacos 配置；
 * 两侧代码均通过本类常量引用，避免版本号写散。</p>
 */
public final class DubboConstants {

    private DubboConstants() {
    }

    // ---------------- 知识召回 RPC 契约 ----------------

    /** 知识召回 RPC 接口全限定名（日志/排查用） */
    public static final String KNOWLEDGE_RETRIEVAL_INTERFACE = "com.medical.dubbo.api.KnowledgeRetrievalDubboService";

    /** 知识召回服务版本（provider/consumer 必须一致；不兼容变更时递增） */
    public static final String KNOWLEDGE_RETRIEVAL_VERSION = "1.0.0";

    /** 知识召回服务分组（与默认分组隔离；Nacos 服务名为 providers:接口:版本:分组） */
    public static final String KNOWLEDGE_RETRIEVAL_GROUP = "medical-ai";

    // ---------------- 通用治理参数 ----------------

    /** 默认 RPC 超时（毫秒），与 Nacos 中 dubbo.provider/consumer.timeout 保持一致 */
    public static final int DEFAULT_TIMEOUT_MS = 10000;

    /** 只读召回查询不重试（避免故障时放大下游压力，由消费端降级为空上下文） */
    public static final int NO_RETRY = 0;

    /** 默认召回上下文片段数 */
    public static final int DEFAULT_TOP_K = 3;

    // ---------------- 协议与端口规划 ----------------

    /** 统一使用 dubbo 原生协议（TCP，二进制 Hessian2 序列化） */
    public static final String PROTOCOL_NAME = "dubbo";

    /** knowledge-service provider Dubbo 端口（仅容器网络内） */
    public static final int KNOWLEDGE_DUBBO_PORT = 20883;

    /** mini-service consumer Dubbo 端口（仅容器网络内，当前不暴露服务） */
    public static final int MINI_DUBBO_PORT = 20882;

    /** 注册中心协议前缀：dubbo.registry.address=nacos://nacos:8848 */
    public static final String REGISTRY_SCHEME = "nacos://";

    /** provider 应用名（spring.application.name） */
    public static final String KNOWLEDGE_APPLICATION = "medical-qa-knowledge-service";

    /** consumer 应用名（spring.application.name） */
    public static final String MINI_APPLICATION = "medical-qa-mini-service";
}
