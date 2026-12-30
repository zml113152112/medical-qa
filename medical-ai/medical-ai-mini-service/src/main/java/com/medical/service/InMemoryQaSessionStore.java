package com.medical.service;

import com.medical.security.AuthContext;
import com.medical.security.LoginUser;
import com.medical.vo.ReferenceVO;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import com.medical.utils.TimeUtil;
/**
 * 第一阶段问答会话内存存储，第四阶段通过 {@code medical.qa.session-store=memory} 保留作回退/单测使用。
 * 默认使用 {@link DbQaSessionStore} 进行数据库持久化。
 *
 * <p>仅保存会话与消息文本，不采集患者身份信息。</p>
 */
@Repository
@ConditionalOnProperty(prefix = "medical.qa", name = "session-store", havingValue = "memory")
public class InMemoryQaSessionStore implements QaSessionStore {

    private final ConcurrentHashMap<String, SessionEntry> sessions = new ConcurrentHashMap<>();
    private final AtomicLong sessionSequence = new AtomicLong(10001);

    @Override
    public StoredSession createOrGet(String sessionId, String title) {
        if (sessionId != null && !sessionId.isBlank()) {
            SessionEntry existing = owned(sessionId);
            if (existing != null) {
                return existing.snapshot();
            }
        }
        String id = "S" + sessionSequence.getAndIncrement();
        SessionEntry created = new SessionEntry(id, currentUserId(), title, now());
        sessions.put(id, created);
        return created.snapshot();
    }

    @Override
    public StoredSession find(String sessionId) {
        SessionEntry entry = sessionId == null ? null : owned(sessionId);
        return entry == null ? null : entry.snapshot();
    }

    @Override
    public List<StoredSession> list() {
        Long userId = currentUserId();
        return sessions.values().stream()
                .filter(e -> userId == null || userId.equals(e.owner))
                .sorted(Comparator.comparing((SessionEntry e) -> e.createTime).reversed())
                .map(SessionEntry::snapshot)
                .toList();
    }

    @Override
    public boolean delete(String sessionId) {
        if (sessionId == null || owned(sessionId) == null) {
            return false;
        }
        return sessions.remove(sessionId) != null;
    }

    @Override
    public StoredMessage append(String sessionId, String role, String content, List<ReferenceVO> references) {
        SessionEntry session = sessionId == null ? null : owned(sessionId);
        if (session == null) {
            return null;
        }
        StoredMessage message = new StoredMessage(UUID.randomUUID().toString(), role, content, now(), references);
        session.messages.add(message);
        return message;
    }

    private Long currentUserId() {
        LoginUser user = AuthContext.get();
        return user == null ? null : user.getId();
    }

    private SessionEntry owned(String sessionId) {
        SessionEntry entry = sessions.get(sessionId);
        Long userId = currentUserId();
        if (entry == null || (userId != null && entry.owner != null && !userId.equals(entry.owner))) {
            return null;
        }
        return entry;
    }

    private String now() {
        return TimeUtil.format(LocalDateTime.now());
    }

    private static final class SessionEntry {
        private final String id;
        private final Long owner;
        private final String title;
        private final String createTime;
        private final List<StoredMessage> messages = new CopyOnWriteArrayList<>();

        SessionEntry(String id, Long owner, String title, String createTime) {
            this.id = id;
            this.owner = owner;
            this.title = title;
            this.createTime = createTime;
        }

        StoredSession snapshot() {
            return new StoredSession(id, title, createTime, new ArrayList<>(messages));
        }
    }
}
