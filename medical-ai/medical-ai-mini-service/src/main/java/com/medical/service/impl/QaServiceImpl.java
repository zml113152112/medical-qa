package com.medical.service.impl;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import com.medical.ai.ChatTurn;
import com.medical.ai.KnowledgeCandidate;
import com.medical.ai.ModelProvider;
import com.medical.common.BusinessException;
import com.medical.common.ResultCode;
import com.medical.config.QaProperties;
import com.medical.bo.ChatBo;
import com.medical.rag.RagPipeline;
import com.medical.rag.RagResult;
import com.medical.security.AuthContext;
import com.medical.security.LoginUser;
import com.medical.security.MedicalSafetyGuard;
import com.medical.security.SafetyCheckResult;
import com.medical.service.ChatRateLimiter;
import com.medical.service.QaService;
import com.medical.service.QaSessionStore;
import com.medical.service.QaSessionStore.StoredMessage;
import com.medical.service.QaSessionStore.StoredSession;
import com.medical.vo.ChatResponse;
import com.medical.vo.HistoryVO;
import com.medical.vo.MessageVO;
import com.medical.vo.ReferenceVO;
import com.medical.vo.SessionVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import com.medical.common.enums.MessageRoleEnum;
import jakarta.annotation.Resource;
/**
 * AI 问答业务实现（不依赖具体模型供应商与会话存储实现）。
 *
 * <p>入口流程：问题校验 → 脱敏 → 输入安全检测 → 连续对话历史加载 → RAG 流水线 →
 * 输出安全检测 → 持久化历史 → 返回答案、来源与消息 ID。</p>
 */
@Service
@Slf4j
public class QaServiceImpl implements QaService {

    private static final int TITLE_MAX_LENGTH = 30;

    @Resource
    public RagPipeline ragPipeline;
    @Resource
    public MedicalSafetyGuard safetyGuard;
    @Resource
    public QaProperties qaProperties;
    @Resource
    public QaSessionStore sessionStore;
    @Resource
    public ModelProvider modelProvider;
    @Resource
    public ChatRateLimiter chatRateLimiter;
    @Resource
    public ObjectProvider<PlatformTransactionManager> transactionManagerProvider;

    /**
     * 仅本地写库使用短事务（CR-007）：Dubbo 召回与大模型调用耗时可达数十秒，
     * 不能与数据库事务共存，否则长持连接并把连接池耗尽。
     */
    private <T> T inLocalTransaction(Supplier<T> work) {
        PlatformTransactionManager manager = transactionManagerProvider == null
                ? null : transactionManagerProvider.getIfAvailable();
        return manager == null ? work.get() : new TransactionTemplate(manager).execute(status -> work.get());
    }

    private record ChatStart(StoredSession session, List<ChatTurn> history, StoredMessage userMessage) {
    }

    @Override
    public ChatResponse chat(ChatBo request) {
        chatRateLimiter.check(requireUserId());
        String question = request.getQuestion() == null ? "" : request.getQuestion().trim();
        // 1. 问题校验（@Valid 已做基础校验，此处按配置再次校验）
        if (question.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_INVALID, "问题不能为空");
        }
        if (question.length() > qaProperties.getMaxQuestionLength()) {
            throw new BusinessException(ResultCode.QUESTION_TOO_LONG,
                    "问题长度不能超过 " + qaProperties.getMaxQuestionLength() + " 字符");
        }
        // 2. 脱敏 + 输入安全检测 + 会话/历史加载（短事务，完成后立即释放连接）
        String sanitized = safetyGuard.sanitize(question);
        ChatStart start = inLocalTransaction(() -> {
            StoredSession created = sessionStore.createOrGet(request.getSessionId(), titleOf(sanitized));
            // 先读取历史再写入当前问题，避免当前问题被重复注入 Prompt
            List<ChatTurn> turns = sessionStore.recentHistory(created.id(),
                    Math.max(1, qaProperties.getHistoryTurns()));
            StoredMessage saved = sessionStore.append(created.id(), MessageRoleEnum.USER.name(), sanitized, List.of());
            return new ChatStart(created, turns, saved);
        });
        StoredSession session = start.session();
        SafetyCheckResult inputCheck = safetyGuard.checkInput(sanitized);

        if (!inputCheck.passed()) {
            log.info("问题被安全规则拦截，命中: {}", inputCheck.matchedKeywords());
            String answer = inputCheck.message() + "\n\n" + qaProperties.getDisclaimer();
            StoredMessage blockedMessage = inLocalTransaction(() ->
                    sessionStore.append(session.id(), MessageRoleEnum.ASSISTANT.name(), answer, List.of()));
            ChatResponse response = ChatResponse.blocked(session.id(), answer,
                    qaProperties.getDisclaimer(), modelProvider.getProviderName());
            response.setMessageId(blockedMessage == null ? null : blockedMessage.id());
            return response;
        }

        // 3. RAG 流水线（Dubbo 召回 + 大模型生成）：完全在数据库事务之外执行
        RagResult result = ragPipeline.execute(sanitized, start.history());
        List<ReferenceVO> references = toReferences(result.references());
        String answer = result.answer() + "\n\n" + qaProperties.getDisclaimer();
        // 真实模型 usage：prompt_tokens 回填 USER 消息，completion/total 写入 ASSISTANT 消息
        com.medical.ai.ModelResponse usage = result.usage();
        StoredMessage assistantMessage = inLocalTransaction(() -> {
            if (usage != null && start.userMessage() != null) {
                sessionStore.updateTokenUsage(start.userMessage().id(), usage.promptTokens());
            }
            return sessionStore.appendWithUsage(session.id(), MessageRoleEnum.ASSISTANT.name(), answer,
                    references,
                    null,
                    usage == null ? null : usage.completionTokens(),
                    usage == null ? null : usage.totalTokens(),
                    usage == null ? result.provider() : usage.model());
        });

        ChatResponse response = new ChatResponse();
        response.setAnswer(answer);
        response.setReferences(references);
        response.setDisclaimer(qaProperties.getDisclaimer());
        response.setProvider(result.provider());
        response.setSessionId(session.id());
        response.setMessageId(assistantMessage == null ? null : assistantMessage.id());
        response.setBlocked(false);
        if (inputCheck.isEmergency()) {
            response.setNotice(inputCheck.notice());
        }
        return response;
    }

    @Override
    public HistoryVO history(int limit) {
        requireUserId();
        int max = Math.max(1, Math.min(limit, 100));
        List<StoredSession> sessions = sessionStore.list();
        List<SessionVO> result = new ArrayList<>();
        for (StoredSession session : sessions) {
            if (result.size() >= max) {
                break;
            }
            result.add(toSessionVO(session));
        }
        HistoryVO history = new HistoryVO();
        history.setTotal(sessions.size());
        history.setSessions(result);
        return history;
    }

    @Override
    public SessionVO getSession(String sessionId) {
        requireUserId();
        StoredSession session = sessionStore.find(sessionId);
        if (session == null) {
            throw new BusinessException(ResultCode.SESSION_NOT_FOUND);
        }
        return toSessionVO(session);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteSession(String sessionId) {
        requireUserId();
        return sessionStore.delete(sessionId);
    }

    private Long requireUserId() {
        LoginUser user = AuthContext.get();
        if (user == null || user.getId() == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        return user.getId();
    }

    private SessionVO toSessionVO(StoredSession session) {
        SessionVO vo = new SessionVO();
        vo.setSessionId(session.id());
        vo.setTitle(session.title());
        vo.setCreateTime(session.createTime());
        List<MessageVO> messages = new ArrayList<>();
        List<StoredMessage> stored = session.messages();
        int maxHistory = qaProperties.getMaxHistorySize();
        int from = Math.max(0, stored.size() - maxHistory);
        for (int i = from; i < stored.size(); i++) {
            StoredMessage m = stored.get(i);
            MessageVO message = new MessageVO();
            message.setMessageId(m.id());
            message.setRole(m.role());
            message.setContent(m.content());
            message.setCreateTime(m.createTime());
            message.setReferences(m.references());
            messages.add(message);
        }
        vo.setMessages(messages);
        return vo;
    }

    private List<ReferenceVO> toReferences(List<KnowledgeCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        List<ReferenceVO> references = new ArrayList<>();
        for (KnowledgeCandidate c : candidates) {
            ReferenceVO vo = new ReferenceVO();
            vo.setDocumentId(c.documentId());
            vo.setChunkId(c.chunkId());
            vo.setTitle(c.title());
            vo.setChunkTitle(c.title());
            vo.setSource(c.source());
            vo.setPublisher(c.publisher());
            vo.setVersion(c.version());
            vo.setSourcePage(c.sourcePage());
            references.add(vo);
        }
        return references;
    }

    private String titleOf(String question) {
        return question.length() > TITLE_MAX_LENGTH ? question.substring(0, TITLE_MAX_LENGTH) + "…" : question;
    }
}
