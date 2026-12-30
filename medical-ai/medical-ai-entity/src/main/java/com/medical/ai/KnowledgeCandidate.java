package com.medical.ai;

import java.io.Serializable;

/**
 * 候选知识片段（检索结果 / Rerank 输入 / Dubbo 召回结果的统一载体）。
 *
 * <p>保留来源、发布机构、版本与页码，满足可追溯引用要求。</p>
 *
 * <p><b>跨模块契约：</b>本类随 {@code KnowledgeRetrievalDubboService} 通过 Dubbo 在
 * knowledge-service 与 mini-service 之间传输，因此实现 {@link Serializable}
 * （固定 serialVersionUID）、保留无参构造器，并同时提供：
 * <ul>
 *   <li>record 风格访问器（{@code chunkId()} / {@code score()} 等）——供服务内部与既有代码使用；</li>
 *   <li>JavaBean getter（{@code getChunkId()} 等）——供 Jackson 序列化为 HTTP 响应（/api/v1/ai/chat 的 references）。</li>
 * </ul>
 * 修改字段名/类型属于接口不兼容变更，需同步调整 {@code DubboConstants} 中的接口版本号。</p>
 */
public class KnowledgeCandidate implements Serializable {

    private static final long serialVersionUID = 1L;

    private String chunkId;
    private String documentId;
    private String title;
    private String content;
    private String source;
    private String publisher;
    private String version;
    private String sourcePage;
    private double score;

    /** Dubbo Hessian2 / Jackson 反序列化需要无参构造器 */
    public KnowledgeCandidate() {
    }

    public KnowledgeCandidate(String chunkId, String documentId, String title, String content,
                              String source, String publisher, String version, String sourcePage, double score) {
        this.chunkId = chunkId;
        this.documentId = documentId;
        this.title = title;
        this.content = content;
        this.source = source;
        this.publisher = publisher;
        this.version = version;
        this.sourcePage = sourcePage;
        this.score = score;
    }

    /** 返回带新相关性得分的副本 */
    public KnowledgeCandidate withScore(double newScore) {
        return new KnowledgeCandidate(chunkId, documentId, title, content,
                source, publisher, version, sourcePage, newScore);
    }

    // ---------------- record 风格访问器（服务内部使用，保持原调用方式不变） ----------------

    public String chunkId() {
        return chunkId;
    }

    public String documentId() {
        return documentId;
    }

    public String title() {
        return title;
    }

    public String content() {
        return content;
    }

    public String source() {
        return source;
    }

    public String publisher() {
        return publisher;
    }

    public String version() {
        return version;
    }

    public String sourcePage() {
        return sourcePage;
    }

    public double score() {
        return score;
    }

    // ---------------- JavaBean getter（Jackson 输出 JSON 字段名与 record 时一致） ----------------

    public String getChunkId() {
        return chunkId;
    }

    public String getDocumentId() {
        return documentId;
    }

    public String getTitle() {
        return title;
    }

    public String getContent() {
        return content;
    }

    public String getSource() {
        return source;
    }

    public String getPublisher() {
        return publisher;
    }

    public String getVersion() {
        return version;
    }

    public String getSourcePage() {
        return sourcePage;
    }

    public double getScore() {
        return score;
    }

    // ---------------- setter（Hessian2 字段反序列化兜底） ----------------

    public void setChunkId(String chunkId) {
        this.chunkId = chunkId;
    }

    public void setDocumentId(String documentId) {
        this.documentId = documentId;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public void setPublisher(String publisher) {
        this.publisher = publisher;
    }

    public void setVersion(String version) {
        this.version = version;
    }

    public void setSourcePage(String sourcePage) {
        this.sourcePage = sourcePage;
    }

    public void setScore(double score) {
        this.score = score;
    }
}
