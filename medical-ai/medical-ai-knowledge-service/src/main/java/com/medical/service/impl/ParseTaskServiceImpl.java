package com.medical.service.impl;


import com.medical.service.AuditService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.medical.common.BusinessException;
import com.medical.common.PageResult;
import com.medical.common.ResultCode;
import com.medical.config.KnowledgeProperties;
import com.medical.entity.MedicalDocumentParseTask;
import com.medical.knowledge.DocumentParseService;
import com.medical.mapper.MedicalDocumentParseTaskMapper;
import com.medical.utils.TimeUtil;
import com.medical.vo.ParseTaskVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import com.medical.service.ParseTaskService;

import com.medical.common.enums.ParseStatusEnum;
import com.medical.common.enums.AuditTargetTypeEnum;
import jakarta.annotation.Resource;
/** 解析任务业务（接口设计 2.12）：状态查询、列表、失败重试。 */
@Service
@Slf4j
public class ParseTaskServiceImpl implements ParseTaskService {

    @Resource
    public MedicalDocumentParseTaskMapper taskMapper;
    @Resource
    public DocumentParseService parseService;
    @Resource
    public KnowledgeProperties properties;
    @Resource
    public AuditService auditService;

    public ParseTaskVO get(Long id) {
        return toVO(requireTask(id));
    }

    public PageResult<ParseTaskVO> list(String documentId, String status, int pageNum, int pageSize) {
        int pn = Math.max(1, pageNum);
        int ps = Math.min(100, Math.max(1, pageSize));
        LambdaQueryWrapper<MedicalDocumentParseTask> wrapper = new LambdaQueryWrapper<MedicalDocumentParseTask>()
                .eq(StringUtils.hasText(documentId), MedicalDocumentParseTask::getDocumentId, parseLong(documentId))
                .eq(StringUtils.hasText(status), MedicalDocumentParseTask::getStatus, status)
                .orderByDesc(MedicalDocumentParseTask::getCreateTime);
        IPage<MedicalDocumentParseTask> result = taskMapper.selectPage(new Page<>(pn, ps), wrapper);
        return PageResult.of(result.getRecords().stream().map(this::toVO).toList(),
                result.getTotal(), pn, ps);
    }

    @Transactional(rollbackFor = Exception.class)
    public ParseTaskVO retry(Long id) {
        MedicalDocumentParseTask task = requireTask(id);
        if (!ParseStatusEnum.FAILED.matches(task.getStatus())) {
            throw new BusinessException(ResultCode.ILLEGAL_STATE_TRANSITION, "仅失败的解析任务可重试");
        }
        int retried = (task.getRetryCount() == null ? 0 : task.getRetryCount()) + 1;
        if (retried > (task.getMaxRetry() == null ? properties.getParse().getMaxRetry() : task.getMaxRetry())) {
            throw new BusinessException(ResultCode.DOCUMENT_PARSE_FAILED, "重试次数已达上限");
        }
        task.setStatus(ParseStatusEnum.PENDING.name());
        task.setStage("UPLOADED");
        task.setProgress(0);
        task.setRetryCount(retried);
        task.setErrorMessage(null);
        task.setStartTime(null);
        task.setFinishTime(null);
        taskMapper.updateById(task);
        auditService.record("PARSE_TASK_RETRY", AuditTargetTypeEnum.PARSE_TASK.name(), String.valueOf(id),
                "重试解析任务，第 " + retried + " 次");
        Runnable triggerParse = () -> {
            try {
                if (properties.getParse().isAsync()) {
                    parseService.runAsync(id);
                } else {
                    parseService.execute(id);
                }
            } catch (Exception e) {
                // 提交后触发失败不能冒泡成接口 500，标记 FAILED 保留重试入口（CR-015）
                log.error("重试触发解析任务 {} 失败: {}", id, e.getMessage());
                markTaskFailed(id, "触发解析失败: " + e.getMessage());
            }
        };
        // 事务提交后再触发解析，避免异步线程读到未提交的任务状态
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    triggerParse.run();
                }
            });
        } else {
            triggerParse.run();
        }
        return toVO(task);
    }

    private void markTaskFailed(Long id, String message) {
        try {
            MedicalDocumentParseTask patch = new MedicalDocumentParseTask();
            patch.setId(id);
            patch.setStatus(ParseStatusEnum.FAILED.name());
            patch.setErrorMessage(message == null ? null : message.substring(0, Math.min(message.length(), 500)));
            patch.setFinishTime(java.time.LocalDateTime.now());
            patch.setUpdateTime(java.time.LocalDateTime.now());
            taskMapper.updateById(patch);
        } catch (Exception e) {
            log.error("标记重试任务 {} 失败状态时出错: {}", id, e.getMessage());
        }
    }

    private MedicalDocumentParseTask requireTask(Long id) {
        MedicalDocumentParseTask task = id == null ? null : taskMapper.selectById(id);
        if (task == null) {
            throw new BusinessException(ResultCode.PARSE_TASK_NOT_FOUND);
        }
        return task;
    }

    public ParseTaskVO toVO(MedicalDocumentParseTask task) {
        ParseTaskVO vo = new ParseTaskVO();
        vo.setId(String.valueOf(task.getId()));
        vo.setDocumentId(String.valueOf(task.getDocumentId()));
        vo.setFileId(String.valueOf(task.getFileId()));
        vo.setStatus(task.getStatus());
        vo.setStage(task.getStage());
        vo.setProgress(task.getProgress());
        vo.setRetryCount(task.getRetryCount());
        vo.setMaxRetry(task.getMaxRetry());
        vo.setChunkCount(task.getChunkCount());
        vo.setTokenTotal(task.getTokenTotal());
        vo.setErrorMessage(task.getErrorMessage());
        vo.setStartTime(TimeUtil.format(task.getStartTime()));
        vo.setFinishTime(TimeUtil.format(task.getFinishTime()));
        vo.setCreateTime(TimeUtil.format(task.getCreateTime()));
        return vo;
    }

    private Long parseLong(String value) {
        try {
            return value == null || value.isBlank() ? null : Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
