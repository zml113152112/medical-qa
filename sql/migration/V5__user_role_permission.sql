-- =============================================================
-- V5：用户 / 角色 / 权限管理（RBAC）与 AI 审核角色
-- 1) 新增 sys_permission（权限点）与 sys_role_permission（角色-权限关联）
-- 2) 种子权限点（35 项，按模块分组）
-- 3) 新增内置角色 AI_REVIEWER（AI 智能审核员：知识库只读 + 提交审核结论）
-- 4) 为 ADMIN / REVIEWER / AI_REVIEWER 授权
-- 幂等：可重复执行（IF NOT EXISTS / ON CONFLICT）
-- 说明：AI 审核账号 ai_reviewer 由 admin-service 启动时 ReviewerInitializer 以 BCrypt 创建，
--       账号密码取自 medical.knowledge.auth.default-reviewer-password（环境变量 DEFAULT_REVIEWER_PASSWORD）。
-- =============================================================

-- ---------- 1. 权限点 ----------
CREATE TABLE IF NOT EXISTS sys_permission (
    id          BIGINT       PRIMARY KEY,
    perm_code   VARCHAR(64)  NOT NULL,
    perm_name   VARCHAR(128) NOT NULL,
    module      VARCHAR(64)  NOT NULL,
    perm_type   VARCHAR(16)  NOT NULL DEFAULT 'ACTION',
    resource    VARCHAR(256),
    http_method VARCHAR(32),
    description VARCHAR(512),
    sort_order  INT          NOT NULL DEFAULT 0,
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_sys_permission_type CHECK (perm_type IN ('MENU', 'ACTION'))
);
COMMENT ON TABLE sys_permission IS '权限点定义（RBAC，角色通过 sys_role_permission 关联）';
COMMENT ON COLUMN sys_permission.perm_code IS '权限编码，如 doc:review / user:create';
COMMENT ON COLUMN sys_permission.module IS '所属模块（前端按模块分组展示）';
CREATE UNIQUE INDEX IF NOT EXISTS uk_sys_permission_code ON sys_permission (perm_code);
CREATE INDEX IF NOT EXISTS idx_sys_permission_module ON sys_permission (module);

-- ---------- 2. 角色-权限关联 ----------
CREATE TABLE IF NOT EXISTS sys_role_permission (
    id            BIGINT    PRIMARY KEY,
    role_id       BIGINT    NOT NULL,
    permission_id BIGINT    NOT NULL,
    create_time   TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_role_permission_role FOREIGN KEY (role_id) REFERENCES sys_role (id) ON DELETE CASCADE,
    CONSTRAINT fk_role_permission_permission FOREIGN KEY (permission_id) REFERENCES sys_permission (id) ON DELETE CASCADE,
    CONSTRAINT uq_sys_role_permission UNIQUE (role_id, permission_id)
);
COMMENT ON TABLE sys_role_permission IS '角色-权限关联（用户经 sys_user.role_id 继承角色权限）';
CREATE INDEX IF NOT EXISTS idx_sys_role_permission_role ON sys_role_permission (role_id);
CREATE INDEX IF NOT EXISTS idx_sys_role_permission_permission ON sys_role_permission (permission_id);

-- ---------- 3. 权限点种子数据（固定 ID 1001~1035） ----------
INSERT INTO sys_permission (id, perm_code, perm_name, module, perm_type, resource, http_method, description, sort_order) VALUES
    (1001, 'doc:view',            '文档查看',       '文档管理',     'MENU',   '/document',                                       'GET',    '查看文档列表与详情', 1),
    (1002, 'doc:upload',          '文档上传',       '文档管理',     'ACTION', '/api/v1/knowledge/document/upload',                'POST',   '上传知识文档', 2),
    (1003, 'doc:update',          '文档编辑',       '文档管理',     'ACTION', '/api/v1/knowledge/document/{id}',                  'PUT',    '修改文档元数据/标签', 3),
    (1004, 'doc:delete',          '文档删除',       '文档管理',     'ACTION', '/api/v1/knowledge/document/{id}',                  'DELETE', '删除草稿/未发布文档', 4),
    (1005, 'doc:review',          '提交审核结论',   '文档管理',     'ACTION', '/api/v1/knowledge/document/{id}/review',           'POST',   '审核通过或驳回文档', 5),
    (1006, 'doc:publish',         '发布文档',       '文档管理',     'ACTION', '/api/v1/knowledge/document/{id}/publish',          'POST',   '发布审核通过的文档', 6),
    (1007, 'doc:offline',         '下线文档',       '文档管理',     'ACTION', '/api/v1/knowledge/document/{id}/offline',          'POST',   '下线已发布文档', 7),
    (1008, 'doc:rollback',        '版本回滚',       '文档管理',     'ACTION', '/api/v1/knowledge/document/{id}/version/{no}/rollback', 'POST', '回滚文档到历史版本', 8),
    (1009, 'chunk:view',          '切片查看',       '切片管理',     'MENU',   '/chunk',                                           'GET',    '查看切片列表与详情', 9),
    (1010, 'chunk:update',        '切片编辑',       '切片管理',     'ACTION', '/api/v1/knowledge/chunk/{id}',                     'PUT',    '编辑切片内容/状态', 10),
    (1011, 'chunk:delete',        '切片删除',       '切片管理',     'ACTION', '/api/v1/knowledge/chunk/{id}',                     'DELETE', '删除切片', 11),
    (1012, 'chunk:rebuild',       '切片重建',       '切片管理',     'ACTION', '/api/v1/knowledge/document/{id}/chunks/rebuild',   'POST',   '按当前参数重建切片', 12),
    (1013, 'category:view',       '分类查看',       '知识分类',     'MENU',   '/category',                                        'GET',    '查看知识分类树', 13),
    (1014, 'category:manage',     '分类维护',       '知识分类',     'ACTION', '/api/v1/knowledge/category',                       'POST',   '新增/编辑/删除知识分类', 14),
    (1015, 'tag:view',            '标签查看',       '标签管理',     'MENU',   '/tag',                                             'GET',    '查看标签列表', 15),
    (1016, 'tag:manage',          '标签维护',       '标签管理',     'ACTION', '/api/v1/knowledge/tag',                            'POST',   '新增/编辑/删除标签', 16),
    (1017, 'parse:view',          '解析任务查看',   '解析任务',     'MENU',   '/parse-task',                                      'GET',    '查看文档解析任务', 17),
    (1018, 'parse:retry',         '解析任务重试',   '解析任务',     'ACTION', '/api/v1/knowledge/parse/task/{id}/retry',          'POST',   '重试失败解析任务', 18),
    (1019, 'vector:view',         '向量化查看',     '向量化与检索', 'MENU',   '/vectorization',                                   'GET',    '查看向量化与 RAG/ES 状态', 19),
    (1020, 'vector:manage',       '向量化执行',     '向量化与检索', 'ACTION', '/api/v1/knowledge/vectorization',                  'POST',   '回填/重建向量、ES 同步补偿', 20),
    (1021, 'rag:debug',           'RAG 检索调试',   '向量化与检索', 'ACTION', '/api/v1/knowledge/rag/**',                         'GET',    '混合检索与重排调试', 21),
    (1022, 'collector:view',      '数据采集查看',   '数据采集',     'ACTION', '/api/v1/knowledge/collector/status',               'GET',    '查看数据采集状态', 22),
    (1023, 'collector:manage',    '数据采集执行',   '数据采集',     'ACTION', '/api/v1/knowledge/collector/run',                  'POST',   '触发数据采集任务', 23),
    (1024, 'dashboard:view',      '首页看板',       '统计与日志',   'MENU',   '/dashboard',                                       'GET',    '查看首页数据看板', 24),
    (1025, 'token:view',          'Token 统计',     '统计与日志',   'MENU',   '/token-usage',                                     'GET',    '查看 Token 用量统计', 25),
    (1026, 'audit:view',          '操作日志',       '统计与日志',   'MENU',   '/audit-log',                                       'GET',    '查看系统审计日志', 26),
    (1027, 'user:view',           '用户查看',       '用户与权限',   'MENU',   '/user',                                            'GET',    '查看后台用户列表', 27),
    (1028, 'user:create',         '新建用户',       '用户与权限',   'ACTION', '/api/v1/admin/users',                              'POST',   '新建后台用户', 28),
    (1029, 'user:update',         '编辑用户',       '用户与权限',   'ACTION', '/api/v1/admin/users/{id}',                         'PUT',    '编辑用户昵称/角色/启停', 29),
    (1030, 'user:delete',         '删除用户',       '用户与权限',   'ACTION', '/api/v1/admin/users/{id}',                         'DELETE', '删除后台用户', 30),
    (1031, 'user:reset-password', '重置密码',       '用户与权限',   'ACTION', '/api/v1/admin/users/{id}/password',                'PUT',    '重置用户密码并吊销令牌', 31),
    (1032, 'role:view',           '角色查看',       '用户与权限',   'MENU',   '/role',                                            'GET',    '查看角色列表', 32),
    (1033, 'role:manage',         '角色维护',       '用户与权限',   'ACTION', '/api/v1/admin/roles',                              'POST',   '新建/编辑/删除角色', 33),
    (1034, 'role:assign',         '角色授权',       '用户与权限',   'ACTION', '/api/v1/admin/roles/{id}/permissions',             'PUT',    '为角色分配权限点', 34),
    (1035, 'permission:view',     '权限点查看',     '用户与权限',   'ACTION', '/api/v1/admin/permissions',                        'GET',    '查看权限点清单', 35)
ON CONFLICT (id) DO UPDATE SET
    perm_code   = EXCLUDED.perm_code,
    perm_name   = EXCLUDED.perm_name,
    module      = EXCLUDED.module,
    perm_type   = EXCLUDED.perm_type,
    resource    = EXCLUDED.resource,
    http_method = EXCLUDED.http_method,
    description = EXCLUDED.description,
    sort_order  = EXCLUDED.sort_order,
    update_time = CURRENT_TIMESTAMP;

-- ---------- 4. 内置角色：AI_REVIEWER（AI 智能审核员） ----------
INSERT INTO sys_role (id, role_code, role_name, description) VALUES
    (4, 'AI_REVIEWER', 'AI 智能审核员', '使用 AI 辅助审核知识内容的专用角色：知识库只读 + 提交审核结论')
ON CONFLICT (id) DO NOTHING;
-- 若历史数据已占用 id=4，则按 role_code 补齐（保持角色编码唯一）
INSERT INTO sys_role (id, role_code, role_name, description)
SELECT (SELECT COALESCE(MAX(id), 0) + 1 FROM sys_role), 'AI_REVIEWER', 'AI 智能审核员',
       '使用 AI 辅助审核知识内容的专用角色：知识库只读 + 提交审核结论'
WHERE NOT EXISTS (SELECT 1 FROM sys_role WHERE role_code = 'AI_REVIEWER')
  AND NOT EXISTS (SELECT 1 FROM sys_role WHERE id = 4);

-- ---------- 5. 角色授权 ----------
-- 5.1 ADMIN：全部权限点
INSERT INTO sys_role_permission (id, role_id, permission_id)
SELECT (r.id * 100000 + p.id), r.id, p.id
FROM sys_role r
JOIN sys_permission p ON p.id BETWEEN 1001 AND 1035
WHERE r.role_code = 'ADMIN'
ON CONFLICT (role_id, permission_id) DO NOTHING;

-- 5.2 REVIEWER / AI_REVIEWER：知识库只读 + 提交审核结论（无写入、发布、系统管理权限）
INSERT INTO sys_role_permission (id, role_id, permission_id)
SELECT (r.id * 100000 + p.id), r.id, p.id
FROM sys_role r
JOIN sys_permission p ON p.perm_code IN (
    'doc:view', 'doc:review', 'chunk:view', 'category:view', 'tag:view',
    'parse:view', 'vector:view', 'rag:debug', 'collector:view'
)
WHERE r.role_code IN ('REVIEWER', 'AI_REVIEWER')
ON CONFLICT (role_id, permission_id) DO NOTHING;
