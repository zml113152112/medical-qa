package com.medical.common;

import lombok.Getter;

/**
 * 统一响应码。
 */
@Getter
public enum ResultCode {

    SUCCESS(200, "success"),
    BAD_REQUEST(400, "请求参数错误"),
    RATE_LIMITED(429, "请求过于频繁，请稍后再试"),
    UNAUTHORIZED(401, "未登录或登录已过期"),
    FORBIDDEN(403, "无权限访问"),
    NOT_FOUND(404, "资源不存在"),
    METHOD_NOT_ALLOWED(405, "请求方法不支持"),
    INTERNAL_ERROR(500, "系统内部错误"),

    // 业务错误码
    PARAM_INVALID(1001, "参数校验失败"),
    BUSINESS_ERROR(1002, "业务处理失败"),
    QUESTION_TOO_LONG(1003, "问题内容过长"),
    SAFETY_BLOCKED(2001, "该问题涉及个体化诊疗或处方用药，无法提供科普回答"),
    KNOWLEDGE_INSUFFICIENT(2002, "资料不足，暂无法回答该问题"),
    PROVIDER_UNAVAILABLE(5001, "AI 模型供应商不可用"),
    SESSION_NOT_FOUND(4004, "会话不存在"),
    MESSAGE_NOT_FOUND(4005, "问答消息不存在"),

    // 第二阶段：知识库管理错误码（见 docs/phase2-api-design.md 0.3）
    FILE_TYPE_UNSUPPORTED(3001, "不支持的文件类型"),
    FILE_TOO_LARGE(3002, "文件超过大小限制"),
    DOCUMENT_NOT_FOUND(3003, "知识文档不存在"),
    DOCUMENT_PARSE_FAILED(3004, "文档解析失败"),
    ILLEGAL_STATE_TRANSITION(3005, "非法状态流转"),
    REVIEW_NOT_APPROVED(3006, "审核未通过，禁止发布"),
    PUBLISHED_LOCKED(3007, "已发布文档禁止删除或修改，请先下线"),
    VERSION_ROLLBACK_FAILED(3008, "版本不存在或回滚失败"),
    CHUNK_PARAM_INVALID(3009, "切片参数非法"),
    CATEGORY_IN_USE(3010, "分类存在子分类或已关联文档，禁止删除"),
    FILE_DUPLICATED(3011, "文件重复（相同 SHA-256 已存在）"),
    PARSE_TASK_NOT_FOUND(3012, "解析任务不存在"),
    CHUNK_NOT_FOUND(3013, "切片不存在"),
    TAG_IN_USE(3014, "标签已被引用，禁止删除"),
    FILE_STORAGE_UNAVAILABLE(4010, "文件存储不可用"),

    // 第三阶段：RAG 检索与向量化（见 docs/phase3-rag-design.md 第 8 节）
    EMBEDDING_DIMENSION_MISMATCH(3101, "Embedding 向量维度与 pgvector 列类型不一致"),
    EMBEDDING_PROVIDER_UNAVAILABLE(3102, "Embedding 供应商不可用"),
    VECTORIZATION_RUNNING(3103, "向量化回填任务正在执行，请稍后重试"),

    // 第六阶段：小程序用户（微信登录与资料）
    WECHAT_NOT_CONFIGURED(6001, "微信小程序登录未配置（请设置 WECHAT_APPID / WECHAT_APP_SECRET）"),
    WECHAT_AUTH_FAILED(6002, "微信登录凭证校验失败，请重试"),
    WECHAT_API_ERROR(6003, "微信接口调用失败，请稍后重试"),
    MINI_USER_NOT_FOUND(6004, "小程序用户不存在"),
    MINI_USER_DISABLED(6005, "账号已停用，请联系管理员"),
    MINI_PHONE_NOT_ALLOWED(6006, "该账号类型或环境不支持获取手机号");

    private final int code;
    private final String message;

    ResultCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
