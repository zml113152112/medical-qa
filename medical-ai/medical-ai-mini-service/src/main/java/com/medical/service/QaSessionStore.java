package com.medical.service;

import com.medical.ai.ChatTurn;
import com.medical.vo.ReferenceVO;

import java.util.ArrayList;
import java.util.List;

import com.medical.common.enums.MessageRoleEnum;
/**
 * 问答会话存储接口（第四阶段：内存 / 数据库持久化可配置切换）。
 *
 * <p>仅保存会话、消息与参考资料文本，不采集患者身份信息。</p>
 */
public interface QaSessionStore {

    StoredSession createOrGet(String sessionId, String title);

    StoredSession find(String sessionId);

    List<StoredSession> list();

    boolean delete(String sessionId);

    StoredMessage append(String sessionId, String role, String content, List<ReferenceVO> references);

    /** 追加带真实 Token 用量的消息；内存实现默认退化为普通 append。 */
    default StoredMessage appendWithUsage(String sessionId, String role, String content,
                                          List<ReferenceVO> references, Long promptTokens,
                                          Long completionTokens, Long totalTokens, String model) {
        return append(sessionId, role, content, references);
    }

    /** 回填 USER 消息的真实 Prompt Token（含 system 与历史上下文）；内存实现无需处理。 */
    default void updateTokenUsage(String messageId, Long promptTokens) {
        // no-op for in-memory store
    }

    /** 取最近 maxTurns 轮连续对话历史（按时间正序，仅 USER/ASSISTANT） */
    default List<ChatTurn> recentHistory(String sessionId, int maxTurns) {
        StoredSession session = find(sessionId);
        if (session == null || maxTurns <= 0) {
            return List.of();
        }
        List<StoredMessage> messages = session.messages();
        int from = Math.max(0, messages.size() - maxTurns * 2);
        List<ChatTurn> history = new ArrayList<>();
        for (int i = from; i < messages.size(); i++) {
            StoredMessage m = messages.get(i);
            if (MessageRoleEnum.isChatRole(m.role())) {
                history.add(ChatTurn.of(m.role(), m.content()));
            }
        }
        return history;
    }

    /** 会话对象 */
    final class StoredSession {
        private final String id;
        private final String title;
        private final String createTime;
        private final List<StoredMessage> messages;

        public StoredSession(String id, String title, String createTime, List<StoredMessage> messages) {
            this.id = id;
            this.title = title;
            this.createTime = createTime;
            this.messages = messages == null ? List.of() : List.copyOf(messages);
        }

        public StoredSession(String id, String title, String createTime) {
            this(id, title, createTime, List.of());
        }

        public String id() { return id; }
        public String title() { return title; }
        public String createTime() { return createTime; }
        public List<StoredMessage> messages() { return messages; }
    }

    /** 消息对象 */
    final class StoredMessage {
        private final String id;
        private final String role;
        private final String content;
        private final String createTime;
        private final List<ReferenceVO> references;

        public StoredMessage(String id, String role, String content, String createTime,
                             List<ReferenceVO> references) {
            this.id = id;
            this.role = role;
            this.content = content;
            this.createTime = createTime;
            this.references = references == null ? List.of() : List.copyOf(references);
        }

        public String id() { return id; }
        public String role() { return role; }
        public String content() { return content; }
        public String createTime() { return createTime; }
        public List<ReferenceVO> references() { return references; }
    }
}
