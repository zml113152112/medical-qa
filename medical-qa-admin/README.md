# medical-qa-admin · Vue3 管理后台

医疗健康知识问答系统的**知识库管理后台**（第二阶段前端），按 `docs/phase2-api-design.md` 第 4 节「管理后台页面 ↔ 接口映射」实现，对接后端 38 个端点。

## 技术栈

| 项 | 版本 / 说明 |
|---|---|
| Vue | 3.5（`<script setup lang="ts">` 组合式 API） |
| 类型系统 | TypeScript 5.9 + `vue-tsc` 2.2（`tsconfig.json` 开启 `strict`） |
| 构建 | Vite 5.2.8 + `vue-tsc --noEmit`（与小程序端统一） |
| UI | Element Plus 2.9 + `@element-plus/icons-vue`，中文 locale |
| 路由 | vue-router 4（hash 模式，便于静态托管） |
| 状态 | Pinia 2（`stores/user.ts`） |
| HTTP | Axios 1.8（`utils/request.ts`，泛型 `get<T>/post<T>`） |

## 启动

```bash
cd medical-qa-admin
npm install
npm run dev          # http://localhost:5173
npm run type-check   # vue-tsc --noEmit，类型检查
npm run build        # vue-tsc --noEmit && vite build，产物 dist/
npm run preview      # 本地预览构建产物
```

开发期 `/api` 由 `vite.config.ts` 代理到 `VITE_PROXY_TARGET`（默认 `http://localhost:8088`，即 Docker 全栈网关），可用 `VITE_PROXY_TARGET=http://x.x.x.x:8088 npm run dev` 指向远程后端。
部署到 Docker 时把 `dist/` 同步到 `D:/medical-qa/app/admin/`，由 `medical-qa-admin-web` 容器（nginx）在 5173 提供；接口通过 `/api/v1` 反代网关。

生产部署把 `dist/` 交给 Nginx，并反向代理 `/api/v1` 到后端（后端已配置 CORS，也可直接跨域）：

```nginx
server {
  listen 80;
  root /usr/share/nginx/html;   # dist/ 内容
  index index.html;
  location / { try_files $uri $uri/ /index.html; }
  location /api/ { proxy_pass http://medical-qa-server:8080; proxy_set_header Host $host; }
}
```

> 路由使用 hash 模式（`#/dashboard`），静态托管无需 history fallback 也能工作；上面的 `try_files` 仅作兜底。

## 登录

演示账号 `admin` / `CHANGE_ME_ADMIN_PASSWORD`，由后端 `medical.knowledge.auth.default-admin-password` 首次初始化，生产必须覆盖。Token 为后端内存存储，后端重启后前端会收到 401 并自动跳回登录页。

## 目录结构

```
src/
├── env.d.ts            # Vite 环境变量与 .vue 类型声明
├── types/models.ts     # 通用接口模型（PageResult、DocumentVO、ChunkVO、TokenUsageVO 等）
├── api/                # 12 个模块，覆盖全部管理端端点，均为 .ts 且带泛型返回
│   ├── auth.ts  document.ts  chunk.ts  parseTask.ts  review.ts
│   ├── category.ts  tag.ts  dashboard.ts  publicKnowledge.ts  vectorization.ts  token.ts
├── utils/
│   ├── request.ts      # Result 解包、Bearer token、401 跳登录、错误码提示、multipart 上传、任务轮询（.ts 泛型）
│   ├── constants.ts    # 状态/错误码/分类类型/文件白名单映射
│   └── format.ts
├── stores/user.ts      # token、当前用户、角色权限
├── router/index.ts     # 路由表、角色守卫、菜单生成（RouteMeta 扩展）
├── layout/AdminLayout.vue
├── components/         # PageHeader、StatusTag
└── views/              # 14 个页面（见下表，均 script setup lang="ts"）
```

> 类型约定：接口层返回 `Promise<T>`（`T` 定义在 `api/*.ts` 或 `types/models.ts`）；页面用 `ref<T[]>([])` / `reactive<T>({...})` 显式声明响应模型，模板绑定由 `vue-tsc` 一并检查。

## 页面 ↔ 接口

| 页面 | 路由 | 主要接口 |
|---|---|---|
| 登录 | `/login` | `/auth/login`、`/auth/current` |
| 首页看板 | `/dashboard` | `/knowledge/dashboard/overview` |
| 文档管理 | `/document` | `/document/page`、分类树、发布/下线/删除、审核记录、C 端可见性 |
| 上传文档 | `/document/upload` | `/document/upload`、`/parse/task/{id}` 轮询、分类/标签下拉 |
| 文档详情 | `/document/:id` | 详情、PUT 修改、`/versions`、`/reviews`、解析任务、`/chunks`、`/tags`、替换文件、版本回滚、重新切片、发布/下线 |
| 切片管理 | `/chunk` | `/document/{id}/chunks`、`PUT /chunk/{id}`、`/status`、`/chunk/rebuild` |
| 审核中心 | `/review` | `/review/todo`、`/document/{id}/review` |
| 知识分类 | `/category` | `/category/tree`、CRUD、`/status` |
| 标签管理 | `/tag` | `/tag` CRUD |
| 解析任务 | `/parse-task` | `/parse/tasks`、`/task/{id}/retry`，支持 5 秒自动刷新 |
| 操作日志 | `/audit-log` | `/audit-log/page` |
| 向量化与 RAG | `/vectorization` | `/vectorization/status`、`/backfill`、`/reindex`、`/rag/search` |
| C 端预览 | `/public-preview` | `/public/categories`、`/public/search`、`/public/document/{id}` |

## 权限与状态

- 菜单由 `router/index.js` 的 `meta.roles` 生成：`ADMIN` 可见全部；`REVIEWER` 可见文档/切片/审核/分类/标签/解析任务/C 端预览，**看板与操作日志仅 ADMIN**（`DashboardController` 标注 `@RequireRole("ADMIN")`）。
- 写操作按钮按 `userStore.isAdmin` 显示/隐藏，与后端 `@RequireRole` 权限矩阵一致；越权时后端返回 403，前端统一提示。
- 三组状态（解析 / 审核 / 文档）在 `StatusTag` 中统一着色，操作前置条件见 `docs/phase2-api-design.md` 3.2 节；常见错误码（3001~3014、4010）在 `utils/constants.js` 中映射为中文提示。

## 关键交互

1. **上传后轮询**：`/document/upload` 返回 `parseTaskId`，`pollParseTask` 每 1.2 秒查询任务状态，页面以进度条 + 8 章流程步骤（UPLOADED → TYPE_CHECK → PARSE → CLEAN → EXTRACT → CHUNK → DONE）展示，终态 PARSED / FAILED 后停止。
2. **雪花 ID 全链路 string 传输**：所有 `id`、`categoryId`、`tagIds` 均为字符串，避免 JS 精度丢失。
3. **时间格式**：日期选择器 `value-format="YYYY-MM-DD"`，时间范围 `YYYY-MM-DD HH:mm:ss`，与后端 `TimeUtil` 一致。
4. **文件校验**：前端先校验后缀与 50MB，后端再做 MIME / 魔数 / SHA-256 去重（重复返回 3011）。

详细页面与联调说明见 [`docs/admin.md`](../docs/admin.md)。
