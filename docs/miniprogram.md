# 小程序用户端设计说明（uni-app 版）

> 对应需求文档 2.1 微信小程序用户端、第四章目录结构，以及本次技术选型调整（uni-app + Vue3 + Vite）。

## 1. 技术选型修正

| 项 | 需求文档 3.2 | 本次实现 | 说明 |
|---|---|---|---|
| 开发方式 | 微信原生小程序（WXML/WXSS/JS 手写） | uni-app (Vue3 + Vite) CLI | 编译产物仍为 WXML/WXSS/JS |
| 语言 | JavaScript | Vue3 SFC（Options API + JS） | 与 Vue3 管理后台栈统一 |
| 构建 | 微信开发者工具直接编译 | `npm run build:mp-weixin` → 导入开发者工具 | 支持 H5 等多端扩展 |
| 目录 | `medical-qa-miniprogram/pages/...` | `D:\medical-qa\medical-qa-miniprogram\src\pages\...` | uni-app CLI 约定增加 `src/` 层级；源码已迁至部署目录 |

修正理由：编译产物符合微信原生规范、不影响合规审核；工程化/组件化能力更强；与 Vue3 管理后台复用技术栈。详见 `medical-qa-miniprogram/README.md`。

## 2. 页面与需求映射

| 需求文档功能 | 实现页面/组件 |
|---|---|
| 首页：AI 问答入口、健康知识搜索、热门问题、三类知识分类、科普文章推荐 | `pages/index/index.vue` |
| AI 智能问答：输入问题、科普回答、参考资料、连续对话、历史、评价、重新提问 | `pages/chat/chat.vue` |
| 疾病百科：6 类分类、名称/简介/症状科普/预防/就医知识/参考资料 | `pages/disease/disease.vue` + `KnowledgeCard` |
| 药品百科：名称/分类/用途/说明书/注意事项/禁忌/来源 | `pages/drug/drug.vue` + `KnowledgeCard` |
| 检查检验百科：名称/目的/准备/流程/指标含义/参考资料 | `pages/examination/examination.vue` + `KnowledgeCard` |
| 个人中心：用户信息、历史问答、收藏、反馈、隐私政策、用户协议、关于我们 | `pages/mine/mine.vue` |
| 首页「健康知识搜索」与百科检索入口（需求 2.1） | `pages/search/search.vue`：关键词 + 分类类型筛选 + 分页 + 最近搜索 |
| 参考资料可追溯（需求 7.4）、知识详情浏览 | `pages/detail/detail.vue`：元信息、章节切片全文、来源链接、收藏、向 AI 提问 |
| 加载/空态/失败重试 | `components/StateView.vue` |

## 3. 接口与服务层

`src/services/request.js`：统一 baseURL（可被 storage 覆盖）、超时、请求头、`Result` 解包、`ApiError` 业务码与错误码中文提示。
`src/services/api.js`：`systemApi` / `aiApi` / `publicApi`（C 端公开只读，第二阶段 32~34）。
`src/services/knowledge.js`：分类树拍平、主题词并发检索去重、推荐按文档去重、百科统一加载 `loadEncyclopedia`。
`src/utils/storage.js`：收藏、最近搜索、会话/历史缓存、反馈标记、服务地址覆盖。

| 功能 | 接口 |
|---|---|
| 后端连通状态 | `GET /api/v1/system/health` |
| 提问 | `POST /api/v1/ai/chat` |
| 历史列表 | `GET /api/v1/ai/history?limit=20` |
| 会话详情 / 删除 | `GET` / `DELETE /api/v1/ai/session/{id}` |
| 分类树（首页 + 百科 tab） | `GET /api/v1/knowledge/public/categories?categoryType=` |
| 推荐 / 百科 / 检索分页 | `GET /api/v1/knowledge/public/search?keyword=&categoryType=&pageNum=&pageSize=` |
| 知识详情（含章节全文） | `GET /api/v1/knowledge/public/document/{id}` |

`API_BASE_URL` 默认 `http://localhost:8088/api/v1`（Docker 网关）；H5 在 localhost 下自动使用相对 `/api/v1`（由 `medical-qa-h5-web` 的 Nginx 反代到 `gateway:8088`，开发时 `vite.config.js` 代理默认也指向 8088）；真机调试可用「我的 → 服务地址设置」写入局域网 IP/线上域名并配置 request 合法域名。

**数据源优先级**：C 端公开接口（免认证、强制 `v_rag_eligible_chunks` 白名单过滤）> 本地科普示例数据（回退时页面强制标注「示例数据」+ `FALLBACK_NOTICE`）。需求 7.3 的知识管理写接口属于第二阶段管理侧，小程序端只调用只读公开接口，符合权限矩阵。

## 4. 医疗安全在前端的落实

| 约束 | 实现 |
|---|---|
| 科普用途声明 | 全局 `DISCLAIMER` + 回答 `disclaimer` 字段 |
| 不推荐处方药/剂量 | 药品百科页顶部醒目提示 |
| 不按单项指标判断疾病 | 检查百科页顶部醒目提示 |
| 紧急症状提示 | 展示后端返回的 `notice`（含 120/急诊） |
| 不写入 API Key | 前端仅配置 baseURL，无密钥 |
| 不采集敏感信息 | 仅本地保存会话 ID、收藏、最近搜索、反馈标记与服务地址 |
| 只展示已审核知识 | 百科/检索/详情/推荐统一走 C 端公开接口的白名单过滤；不存在或已下线返回 3003 并展示友好提示 |
| 示例数据不冒充医学资料 | 后端不可达或该分类暂无发布内容时回退示例，页面显示「示例数据」与科普声明 |

## 5. 工具与验收

工具已安装：微信开发者工具 2.02.0（`D:\Program Files\微信web开发者工具\微信开发者工具.exe`）、HBuilderX（`D:\Program Files\HBuilderX\HBuilderX.exe`）；原始下载包在 `C:\Users\zml\Downloads\medical-qa-tools\`；Node/npm 与 uni-app CLI 依赖已安装。

源码与构建命令（源码位于 `D:\medical-qa\medical-qa-miniprogram`）：

```bash
cd D:\medical-qa\medical-qa-miniprogram
npm install                 # 依赖已安装
npm run build:mp-weixin     # 产物 dist/build/mp-weixin（appid=wxCHANGE_ME_APPID，urlCheck=false）
npm run build:h5            # 产物 dist/build/h5，同步到 D:\medical-qa\app\h5（5174 容器）
```

已验证产物 `dist/build/mp-weixin/` 含 `app.json`（**8 页面 + 3 tabBar**）、`project.config.json`、各页面 wxml/wxss/js/json、`components/{KnowledgeCard,StateView}.*`、`services/{request,api,knowledge}.js`、`utils/{constants,format,storage}.js`。

运行验证（两条路径）：
1. 微信开发者工具导入 `D:\medical-qa\medical-qa-miniprogram`（根目录 `project.config.json` 已设 `miniprogramRoot=dist/build/mp-weixin/`、`appid=wxCHANGE_ME_APPID`、`urlCheck=false`；也可直接导入 `dist\build\mp-weixin`），点「编译」即可操作完整链路：首页分类/推荐 → 检索 → 详情/收藏 → 热门问题进问答 → 参考资料「查看原文」；
2. H5 预览 `http://localhost:5174/#/pages/index/index`（由 `medical-qa-h5-web` 容器托管 `app\h5`，与管理后台 5173 端口错开；Tailscale 组网时把 localhost 换成 `<TAILSCALE_NODE_IP>`）。
   验收脚本 `node D:\medical-qa\scripts\verify-miniprogram.js`（未配 DeepSeek Key 时 AI 问答 3 项失败属预期，其余通过；当前 27 PASS / 3 FAIL）。
