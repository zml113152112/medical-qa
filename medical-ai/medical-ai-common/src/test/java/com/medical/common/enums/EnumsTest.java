package com.medical.common.enums;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 枚举数字编码 code、英文名 name、中文描述 desc 及匹配方法测试。 */
class EnumsTest {

    @Test
    void enableStatusCodesAndChecks() {
        assertEquals(1, EnableStatusEnum.ENABLED.code());
        assertEquals(0, EnableStatusEnum.DISABLED.code());
        assertEquals("ENABLED", EnableStatusEnum.ENABLED.name());
        assertEquals("启用", EnableStatusEnum.ENABLED.desc());
        assertEquals("禁用", EnableStatusEnum.DISABLED.desc());

        assertTrue(EnableStatusEnum.isEnabled("ENABLED"));
        assertFalse(EnableStatusEnum.isEnabled("enabled"));
        assertFalse(EnableStatusEnum.isEnabled("启用"));
        assertTrue(EnableStatusEnum.isEnabled(1));
        assertTrue(EnableStatusEnum.isEnabled("1"));
        assertFalse(EnableStatusEnum.isEnabled(0));
        assertTrue(EnableStatusEnum.isDisabled(0));
        assertTrue(EnableStatusEnum.isDisabled("0"));
        assertFalse(EnableStatusEnum.isDisabled(1));
        assertTrue(EnableStatusEnum.isDisabled("DISABLED"));
        assertTrue(EnableStatusEnum.ENABLED.matches("ENABLED"));
        assertTrue(EnableStatusEnum.ENABLED.matches("启用"));
        assertTrue(EnableStatusEnum.ENABLED.matches("1"));
        assertFalse(EnableStatusEnum.DISABLED.matches("启用"));
        assertEquals(EnableStatusEnum.ENABLED, EnableStatusEnum.of("启用"));
        assertEquals(EnableStatusEnum.ENABLED, EnableStatusEnum.of("1"));
        assertEquals(EnableStatusEnum.DISABLED, EnableStatusEnum.ofCode(0));
        assertEquals(EnableStatusEnum.ENABLED, EnableStatusEnum.ofName("enabled"));
        assertTrue(EnableStatusEnum.isValid(" disabled "));
        assertTrue(EnableStatusEnum.isValid("禁用"));
        assertFalse(EnableStatusEnum.isValid("ON"));
        assertNull(EnableStatusEnum.of(null));
    }

    @Test
    void roleCodes() {
        assertEquals(1, RoleCodeEnum.ADMIN.code());
        assertEquals("AI_REVIEWER", RoleCodeEnum.AI_REVIEWER.name());
        assertEquals(3, RoleCodeEnum.AI_REVIEWER.code());
        assertEquals("AI审核员", RoleCodeEnum.AI_REVIEWER.desc());
        assertEquals("普通用户", RoleCodeEnum.USER.desc());

        assertTrue(RoleCodeEnum.isAdmin("admin"));
        assertTrue(RoleCodeEnum.isAdmin("ADMIN"));
        assertFalse(RoleCodeEnum.isAdmin("REVIEWER"));
        assertTrue(RoleCodeEnum.isBuiltin("reviewer"));
        assertFalse(RoleCodeEnum.isBuiltin("GUEST"));
        assertTrue(RoleCodeEnum.ADMIN.matches("管理员"));
        assertTrue(RoleCodeEnum.ADMIN.matches("1"));
        assertEquals(RoleCodeEnum.ADMIN, RoleCodeEnum.of("管理员"));
        assertEquals(RoleCodeEnum.USER, RoleCodeEnum.ofCode(4));
        assertEquals(RoleCodeEnum.ADMIN, RoleCodeEnum.ofName("admin"));
        assertTrue(RoleCodeEnum.isValid("管理员"));
        // 权限判定按数字编码比较：支持数字/数字字符串/库内英文名，中文描述不命中
        assertTrue(RoleCodeEnum.isAdmin(1));
        assertTrue(RoleCodeEnum.isAdmin("1"));
        assertFalse(RoleCodeEnum.isAdmin(0));
        assertFalse(RoleCodeEnum.isAdmin(4));
        assertTrue(RoleCodeEnum.isBuiltin(4));
        assertTrue(RoleCodeEnum.isBuiltin("4"));
        assertFalse(RoleCodeEnum.isBuiltin(9));
        assertFalse(RoleCodeEnum.isAdmin("管理员"));
        assertFalse(RoleCodeEnum.isBuiltin("管理员"));
    }

    @Test
    void documentReviewParseStatuses() {
        assertEquals(2, DocumentStatusEnum.PUBLISHED.code());
        assertEquals("PUBLISHED", DocumentStatusEnum.PUBLISHED.name());
        assertEquals("已发布", DocumentStatusEnum.PUBLISHED.desc());
        assertTrue(DocumentStatusEnum.PUBLISHED.matches("PUBLISHED"));
        assertTrue(DocumentStatusEnum.PUBLISHED.matches("已发布"));
        assertTrue(DocumentStatusEnum.PUBLISHED.matches("2"));
        assertFalse(DocumentStatusEnum.DRAFT.matches("PUBLISHED"));
        assertEquals(DocumentStatusEnum.OFFLINE, DocumentStatusEnum.of("已下线"));
        assertEquals(DocumentStatusEnum.PUBLISHED, DocumentStatusEnum.ofCode(2));

        assertEquals("已通过", ReviewStatusEnum.APPROVED.desc());
        assertEquals(2, ReviewStatusEnum.APPROVED.code());
        assertTrue(ReviewStatusEnum.APPROVED.matches("APPROVED"));

        assertEquals(3, ReviewActionEnum.REJECT.code());
        assertEquals("REJECT", ReviewActionEnum.REJECT.name());
        assertEquals("驳回", ReviewActionEnum.REJECT.desc());
        assertEquals(ReviewActionEnum.APPROVE, ReviewActionEnum.of("通过审核"));
        assertEquals(ReviewActionEnum.SUBMIT, ReviewActionEnum.ofCode(1));

        assertEquals("已解析", ParseStatusEnum.PARSED.desc());
        assertEquals(3, ParseStatusEnum.PARSED.code());
        assertTrue(ParseStatusEnum.PARSED.matches("PARSED"));
        assertEquals("PARSING", ParseStatusEnum.of("解析中").name());
        assertEquals(ParseStatusEnum.FAILED, ParseStatusEnum.ofCode(4));
        assertTrue(ParseStatusEnum.FAILED.matches("解析失败"));
        assertNull(ParseStatusEnum.of("DONE"));
    }

    @Test
    void categoryMessageSessionAuditEnums() {
        assertEquals(3, CategoryTypeEnum.EXAMINATION.code());
        assertEquals("EXAMINATION", CategoryTypeEnum.EXAMINATION.name());
        assertEquals("检查", CategoryTypeEnum.EXAMINATION.desc());
        assertTrue(CategoryTypeEnum.isValid("OTHER"));
        assertTrue(CategoryTypeEnum.isValid("其他"));
        assertTrue(CategoryTypeEnum.isValid("5"));
        assertFalse(CategoryTypeEnum.isValid("NEWS"));
        assertEquals(CategoryTypeEnum.DISEASE, CategoryTypeEnum.of("疾病"));
        assertEquals(CategoryTypeEnum.OTHER, CategoryTypeEnum.ofCode(5));

        assertTrue(MessageRoleEnum.isChatRole("USER"));
        assertTrue(MessageRoleEnum.isChatRole("ASSISTANT"));
        assertFalse(MessageRoleEnum.isChatRole("SYSTEM"));
        assertFalse(MessageRoleEnum.isChatRole("user"));
        assertFalse(MessageRoleEnum.isChatRole("用户"));
        assertTrue(MessageRoleEnum.isChatRole(1));
        assertTrue(MessageRoleEnum.isChatRole(2));
        assertTrue(MessageRoleEnum.isChatRole("2"));
        assertFalse(MessageRoleEnum.isChatRole(0));
        assertFalse(MessageRoleEnum.isChatRole(3));
        assertEquals("user", MessageRoleEnum.USER.apiRole());
        assertEquals("assistant", MessageRoleEnum.ASSISTANT.apiRole());
        assertEquals(1, MessageRoleEnum.USER.code());
        assertEquals("用户", MessageRoleEnum.USER.desc());
        assertEquals(MessageRoleEnum.ASSISTANT, MessageRoleEnum.of("助手"));
        assertEquals(MessageRoleEnum.ASSISTANT, MessageRoleEnum.ofCode(2));

        assertEquals(1, SessionStatusEnum.ACTIVE.code());
        assertEquals("ACTIVE", SessionStatusEnum.ACTIVE.name());
        assertEquals("活跃", SessionStatusEnum.ACTIVE.desc());
        assertEquals(SessionStatusEnum.ACTIVE, SessionStatusEnum.of("活跃"));
        assertEquals(SessionStatusEnum.ACTIVE, SessionStatusEnum.ofCode(1));

        assertEquals(1, AuditTargetTypeEnum.DOCUMENT.code());
        assertEquals("DOCUMENT", AuditTargetTypeEnum.DOCUMENT.name());
        assertEquals("文档", AuditTargetTypeEnum.DOCUMENT.desc());
        assertEquals(AuditTargetTypeEnum.PARSE_TASK, AuditTargetTypeEnum.of("解析任务"));
        assertEquals(AuditTargetTypeEnum.INDEX, AuditTargetTypeEnum.ofCode(7));
    }
}
