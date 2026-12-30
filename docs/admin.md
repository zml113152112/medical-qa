# Vue3 管理后台设计与联调说明

> 对应工程：`medical-qa-admin/`；接口契约：[phase2-api-design.md](phase2-api-design.md) 第 4 节「管理后台页面 ↔ 接口映射」。
> 状态：**14 个页面已实现**（含第三阶段「向量化与 RAG」页），`npm install` + `npm run build` 通过（页面按需分包）。

## 1. 前端架构

```text
浏览器 (Vue3 SPA, hash 路由)
   │  /api/v1/**  (Axios + Bearer token)
   ▼
Vite dev / Nginx :5173  ──/api──▶  Spring Cloud Gateway :8088
   │                                    │
   └── dist/ 静态托管 (Nginx)           └── PostgreSQL 16 + pgvector 0.8.7
```

- `utils/request.js` 是唯一出口：`Result<T>` 统一解包（`code===200` 返回 `data`），非 200 按 `ERROR_CODE_TEXT` 提示中文错误；`401` 清 token 并跳转登录；`403` 提示无权限；网络异常/超时单独提示。支持 `silent` 配置（轮询时静默）、`upload()` multipart 封装。
- `stores/user.js` 持久化 token 与用户到 localStorage，`fetchCurrent()` 在路由守卫中补全角色；`hasRole()` 用于按钮级权限。
- `router/index.js` 的 `beforeEach`：未登录跳 `/login`、已登录访问登录页跳首页、按 `meta.roles` 拦截越权；`visibleMenus()` 由路由表生成侧边栏，避免菜单与权限两处维护。

## 2. 页面清单与状态机落地

| # | 页面 | 关键业务规则（与后端 3.2 前置条件矩阵一致） |
|---|---|---|
| 1 | 登录 | 错误密码 401；后端重启 token 失效后自动回登录 |
| 2 | 首页看板 | 10 项统计 + 发布/审核/解析进度条 + 最近 10 条文档，仅 ADMIN |
| 3 | 文档管理 | 15 个查询条件（标题、分类、类型、三组状态、机构、到期、创建时间区间、分页）；发布弹窗填生效/失效日期、下线填原因、删除二次确认、审核记录、C 端可见性检查 |
| 4 | 上传文档 | 文件后缀/大小前端预检；标题、分类、来源、机构、来源地址、版本、三个日期、标签多选、变更说明；提交后轮询解析任务并展示 8 章流程步骤 |
| 5 | 文档详情 | 6 个 Tab：概览 / 编辑元数据 / 版本与回滚 / 审核记录 / 解析任务 / 切片；编辑即生成新版本，替换文件与回滚均重新触发解析 |
| 6 | 切片管理 | 文档下拉 + 状态筛选 + 分页；展开行看正文与 `context_meta`；编辑（重算 hash、重置向量化）、启停、按 500~800 / 80~120 参数重建 |
| 7 | 审核中心 | 待审列表（PARSED + PENDING）、通过/驳回（驳回意见必填）、切片与详情跳转 |
| 8 | 知识分类 | 树形表格、按类型筛选、新增子分类、编辑、启停、删除（3010 提示） |
| 9 | 标签管理 | 关键字查询、CRUD（被引用返回 3014） |
| 10 | 解析任务 | 文档 ID / 状态筛选、进度、重试次数、失败原因、ADMIN 重试、5 秒自动刷新 |
| 11 | 操作日志 | 操作人 / 类型 / 目标类型 / 时间范围筛选，详情弹窗展示已脱敏 `detail` |
| 12 | 向量化与 RAG | 第三阶段：回填覆盖率 / 语义模型供应商、配置维度与 pgvector 库列类型一致性核对（不一致显示红色告警）/ 增量回填 / 全量重建 / 最近回填结果 / 混合检索调试（词法、向量、融合分）；写操作仅 ADMIN |
| 13 | C 端预览 | 免认证调用公开只读接口：分类树、关键词搜索、文档详情，验证白名单过滤与科普声明 |

> 共 14 个 Vue 页面文件（登录 + 12 类业务页面），路由共 13 个业务路径；第三阶段设计见 [phase3-rag-design.md](phase3-rag-design.md)。

## 3. 权限一致性

| 角色 | 可见菜单 | 写操作 |
|---|---|---|
| ADMIN | 全部（含看板、操作日志） | 全部 |
| REVIEWER | 文档、切片、审核、分类、标签、解析任务、C 端预览 | 仅审核结论（`/document/{id}/review`） |

后端由 `AuthInterceptor` + `@RequireRole` 兜底，前端隐藏按钮只是体验优化，不构成安全边界。

## 4. 错误码提示

`utils/constants.js` 固化了第一阶段与第二阶段全部错误码的中文文案（2001/2002/3001~3014/4004/4010/5001 等）。典型场景：

- `3006` 未审核发布、`3007` 已发布文档禁止修改/删除/重建切片/替换文件/回滚 → 提示「请先下线」；
- `3009` 切片参数非法 → 重建弹窗用 `el-input-number` 限定 500~800 / 80~120 并校验 `max >= min`；
- `3010` 分类有子分类或关联文档、`3011` 文件重复、`3014` 标签被引用 → 直接展示后端中文消息；
- `401` 由拦截器统一清理登录态并跳转，不重复弹错。

## 5. 联调与验收

```bash
# 1. 后端（先启动 PG / 后端，见 docs/deployment.md 与 README 第九节）
cd medical-qa-admin && npm install && npm run dev

# 2. 浏览器打开 http://localhost:5173/#/login，用 admin / CHANGE_ME_ADMIN_PASSWORD 登录

# 3. 命令行快速验证代理
curl -s -X POST http://localhost:5173/api/v1/auth/login \
  -H "Content-Type: application/json" -d '{"username":"admin","password":"CHANGE_ME_ADMIN_PASSWORD"}'
curl -s http://localhost:5173/api/v1/knowledge/public/categories
```

**验收路径**：首页看板 → 上传一个 txt/pdf → 观察解析进度到 PARSED → 文档详情看切片与版本 → 审核中心通过 → 文档管理发布 → C 端预览搜索命中 → 下线后 C 端预览不再命中 → 操作日志出现全链路审计记录。

## 6. 实现取舍

- 采用 **hash 路由**：静态托管无需服务端 rewrite，部署最简单。
- Element Plus **全量引入**（构建 CSS 368KB / gzip 50KB、主包 JS 1.29MB / gzip 423KB），换取开发可靠性；13 个页面已按路由代码分包。后续可按需引入进一步瘦身。
- 不引入图表库：看板用 Element Plus 统计卡 + 进度条表达，避免额外依赖；如需趋势图可在第三阶段接入 ECharts。
- 不实现用户管理页面：第二阶段接口契约中无 `/sys_user` 管理端点，用户体系属第四阶段。
- 文件上传不使用 `el-upload` 自动上传，而是手动 `FormData`，以便与后端 `DocumentUploadForm` 的字段逐一对齐并统一走 `Result` 解包。
