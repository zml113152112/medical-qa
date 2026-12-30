package com.medical.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.medical.ai.ChatTurn;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.entity.QaMessage;
import com.medical.entity.QaReference;
import com.medical.entity.QaSession;
import com.medical.mapper.QaMessageMapper;
import com.medical.mapper.QaReferenceMapper;
import com.medical.mapper.QaSessionMapper;
import com.medical.vo.ReferenceVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.medical.common.enums.SessionStatusEnum;
import com.medical.security.AuthContext;
import com.medical.security.LoginUser;
import com.medical.utils.TimeUtil;
import jakarta.annotation.Resource;
/**
 * 第四阶段问答历史持久化实现（qa_session / qa_message / qa_reference）。
 *
 * <p>通过 {@code medical.qa.session-store=db} 启用（默认），主键统一为雪花 ID 字符串，
 * 与前端会话 ID 保持字符串契约，不采集患者身份信息。</p>
 */
@Repository
@ConditionalOnProperty(prefix = "medical.qa", name = "session-store", havingValue = "db", matchIfMissing = true)
@Slf4j
public class DbQaSessionStore implements QaSessionStore {

    private static final int MAX_SESSIONS = 200;

    @Resource
    public QaSessionMapper sessionMapper;
    @Resource
    public QaMessageMapper messageMapper;
    @Resource
    public QaReferenceMapper referenceMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public StoredSession createOrGet(String sessionId, String title) {
        Long id = parseId(sessionId);
        if (id != null) {
            QaSession existing = ownedSession(id);
            if (existing != null) {
                return loadSession(existing);
            }
            // 指定会话 ID 但不存在或归属其他用户：拒绝访问，避免越权读写或借 ID 创建新会话
            throw new BusinessException(ResultCode.SESSION_NOT_FOUND);
        }
        QaSession session = new QaSession();
        session.setId(IdWorker.getId());
        session.setUserId(currentUserId());
        session.setTitle(title);
        session.setStatus(SessionStatusEnum.ACTIVE.name());
        LocalDateTime now = LocalDateTime.now();
        session.setCreateTime(now);
        session.setUpdateTime(now);
        sessionMapper.insert(session);
        return new StoredSession(String.valueOf(session.getId()), title, TimeUtil.formatOrEmpty(now), List.of());
    }

    @Override
    public StoredSession find(String sessionId) {
        Long id = parseId(sessionId);
        return id == null ? null : findById(id);
    }

    @Override
    public List<StoredSession> list() {
        List<QaSession> rows = sessionMapper.selectActiveSessions(MAX_SESSIONS, currentUserId());
        List<StoredSession> result = new ArrayList<>();
        for (QaSession row : rows) {
            result.add(loadSession(row));
        }
        return result;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(String sessionId) {
        Long id = parseId(sessionId);
        QaSession owned = id == null ? null : ownedSession(id);
        if (owned == null) {
            return false;
        }
        // qa_message / qa_reference 通过外键 ON DELETE CASCADE 级联删除
        return sessionMapper.deleteById(owned.getId()) > 0;
    }

    @Override
    public StoredMessage append(String sessionId, String role, String content, List<ReferenceVO> references) {
        return appendWithUsage(sessionId, role, content, references, null, null, null, null);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public StoredMessage appendWithUsage(String sessionId, String role, String content,
                                         List<ReferenceVO> references, Long promptTokens,
                                         Long completionTokens, Long totalTokens, String model) {
        Long sid = parseId(sessionId);
        if (sid == null || ownedSession(sid) == null) {
            return null;
        }
        QaMessage message = new QaMessage();
        message.setId(IdWorker.getId());
        message.setSessionId(sid);
        message.setRole(role);
        message.setContent(content);
        message.setPromptTokens(promptTokens);
        message.setCompletionTokens(completionTokens);
        message.setTotalTokens(totalTokens);
        message.setModel(model);
        LocalDateTime now = LocalDateTime.now();
        message.setCreateTime(now);
        messageMapper.insert(message);

        QaSession session = new QaSession();
        session.setId(sid);
        session.setUpdateTime(now);
        sessionMapper.updateById(session);

        List<ReferenceVO> savedRefs = references == null ? List.of() : references;
        if (!savedRefs.isEmpty()) {
            for (ReferenceVO ref : savedRefs) {
                QaReference entity = new QaReference();
                entity.setId(IdWorker.getId());
                entity.setMessageId(message.getId());
                entity.setDocumentId(parseId(ref.getDocumentId()));
                entity.setChunkId(parseId(ref.getChunkId()));
                entity.setTitle(ref.getTitle() != null ? ref.getTitle()
                        : (ref.getSource() != null ? ref.getSource() : "参考资料"));
                entity.setPublisher(ref.getPublisher());
                entity.setVersion(ref.getVersion());
                entity.setSourcePage(ref.getSourcePage());
                entity.setCreateTime(now);
                referenceMapper.insert(entity);
            }
        }
        return new StoredMessage(String.valueOf(message.getId()), role, content, TimeUtil.formatOrEmpty(now), savedRefs);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateTokenUsage(String messageId, Long promptTokens) {
        if (promptTokens == null) {
            return;
        }
        Long id = parseId(messageId);
        if (id == null) {
            return;
        }
        QaMessage update = new QaMessage();
        update.setId(id);
        update.setPromptTokens(promptTokens);
        messageMapper.updateById(update);
    }

    @Override
    public List<ChatTurn> recentHistory(String sessionId, int maxTurns) {
        Long sid = parseId(sessionId);
        if (sid == null || maxTurns <= 0 || ownedSession(sid) == null) {
            return List.of();
        }
        List<QaMessage> rows = messageMapper.selectRecentMessages(sid, maxTurns * 2);
        Collections.reverse(rows);
        return rows.stream().map(m -> ChatTurn.of(m.getRole(), m.getContent())).toList();
    }

    private Long currentUserId() {
        LoginUser user = AuthContext.get();
        return user == null ? null : user.getId();
    }

    /** 仅返回当前用户有权访问的活跃会话，防止通过 ID 越权读取/写入/删除 */
    private QaSession ownedSession(Long id) {
        if (id == null) {
            return null;
        }
        QaSession row = sessionMapper.selectById(id);
        if (!SessionStatusEnum.ACTIVE.matches(row == null ? null : row.getStatus())) {
            return null;
        }
        Long userId = currentUserId();
        if (userId != null && !userId.equals(row.getUserId())) {
            return null;
        }
        return row;
    }

    private StoredSession findById(Long id) {
        QaSession row = ownedSession(id);
        return row == null ? null : loadSession(row);
    }

    private StoredSession loadSession(QaSession row) {
        List<QaMessage> messages = messageMapper.selectList(new LambdaQueryWrapper<QaMessage>()
                .eq(QaMessage::getSessionId, row.getId())
                .orderByAsc(QaMessage::getCreateTime)
                .orderByAsc(QaMessage::getId));
        Map<Long, List<ReferenceVO>> refsByMessage = new LinkedHashMap<>();
        if (!messages.isEmpty()) {
            List<Long> messageIds = messages.stream().map(QaMessage::getId).toList();
            List<QaReference> refs = referenceMapper.selectList(new LambdaQueryWrapper<QaReference>()
                    .in(QaReference::getMessageId, messageIds)
                    .orderByAsc(QaReference::getId));
            for (QaReference ref : refs) {
                ReferenceVO vo = new ReferenceVO();
                vo.setDocumentId(ref.getDocumentId() == null ? null : String.valueOf(ref.getDocumentId()));
                vo.setChunkId(ref.getChunkId() == null ? null : String.valueOf(ref.getChunkId()));
                vo.setTitle(ref.getTitle());
                vo.setPublisher(ref.getPublisher());
                vo.setVersion(ref.getVersion());
                vo.setSourcePage(ref.getSourcePage());
                refsByMessage.computeIfAbsent(ref.getMessageId(), k -> new ArrayList<>()).add(vo);
            }
        }
        List<StoredMessage> stored = new ArrayList<>();
        for (QaMessage m : messages) {
            stored.add(new StoredMessage(String.valueOf(m.getId()), m.getRole(), m.getContent(),
                    TimeUtil.formatOrEmpty(m.getCreateTime()), refsByMessage.getOrDefault(m.getId(), List.of())));
        }
        return new StoredSession(String.valueOf(row.getId()), row.getTitle(), TimeUtil.formatOrEmpty(row.getCreateTime()), stored);
    }

    private Long parseId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.valueOf(value.trim());
        } catch (NumberFormatException e) {
            log.debug("非数字会话/文档 ID，按新建会话处理: {}", value);
            return null;
        }
    }

}
