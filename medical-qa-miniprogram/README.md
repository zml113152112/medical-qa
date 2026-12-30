# medical-qa-miniprogram（uni-app 小程序用户端）

基于 **uni-app + Vue3 + Vite** 开发的微信小程序用户端，编译产物为标准微信原生小程序代码（WXML / WXSS / JS），可直接导入微信开发者工具运行。

## 一、已安装/使用的工具

| 工具 | 位置 | 用途 |
|---|---|---|
| Node.js v22.23.4 + npm 10.9.9 | 已安装（npm 镜像 `https://registry.npmmirror.com/`） | uni-app CLI 构建与依赖管理 |
| 微信开发者工具 2.02.0（Windows x64） | `D:\Program Files\微信web开发者工具\微信开发者工具.exe`（CLI：`cli.bat`） | 导入 `dist/build/mp-weixin`、模拟器/真机预览、调试上传 |
| HBuilderX 正式版（uni-app 官方 IDE） | `D:\Program Files\HBuilderX\HBuilderX.exe` | 可视化开发/运行 uni-app 项目（可选，CLI 方式不依赖） |
| uni-app CLI 工具链 | 项目 `node_modules/`（563 个包） | `npm run build:mp-weixin` / `build:h5` |

> 原始下载包保留在 `C:\Users\zml\Downloads\medical-qa-tools\`（`wechat_devtools_2.02.2612010_win32_x64.exe`、`HBuilderX.zip`）。
> 微信开发者工具已静默安装至 `D:\Program Files\微信web开发者工具`，HBuilderX 已解压至 `D:\Program Files\HBuilderX`。

## 二、开发命令

```bash
cd medical-qa-miniprogram

npm install                 # 已执行
npm run dev:mp-weixin       # 监听编译，配合微信开发者工具实时预览
npm run build:mp-weixin     # 构建微信小程序产物 → dist/build/mp-weixin/
npm run build:h5            # 构建 H5 产物 → dist/build/h5/
npm run dev:h5              # H5 开发预览（vite proxy 默认指向 8088；若 5174 已被 Docker H5 容器占用会换端口）
```

构建输出：`dist/build/mp-weixin/`（标准微信原生小程序产物，`project.config.json` 已配置 `appid=wxCHANGE_ME_APPID`，`urlCheck=false`）与 `dist/build/h5/`（构建后同步到 `D:/medical-qa/app/h5`，由 Docker `medical-qa-h5-web` 容器在 5174 提供）。
项目根目录另有 `project.config.json`（`appid=wxCHANGE_ME_APPID`、`miniprogramRoot="dist/build/mp-weixin/"`、`urlCheck=false`），因此**直接导入项目根目录**即可运行，无需手动进入 `dist`。
`src/utils/constants.js` 的 `API_BASE_URL` 默认 `http://localhost:8088/api/v1`（Docker 全栈网关）；H5 在 localhost 下自动走相对路径 `/api/v1` 由 nginx 反代。

## 三、导入微信开发者工具

1. 打开 `D:\Program Files\微信web开发者工具\微信开发者工具.exe`，微信扫码登录；
2. 选择「导入项目」，项目目录选 `D:\medical-qa\medical-qa-miniprogram`（根目录 `project.config.json` 已通过 `miniprogramRoot` 指向 `dist/build/mp-weixin/`）；也可直接选 `D:\medical-qa\medical-qa-miniprogram\dist\build\mp-weixin`；
3. AppID 已配置为你自己的 `wxCHANGE_ME_APPID`（同时写在 `src/manifest.json` 与两处 `project.config.json`，重新 `npm run build:mp-weixin` 不会丢）；
4. 「不校验合法域名」已通过 `urlCheck: false` 配好；若界面仍提示，可在「详情 → 本地设置」再勾选一次「不校验合法域名、web-view（业务域名）、TLS 版本以及 HTTPS 证书」；
5. 点击「编译」即可在模拟器查看。也可用 CLI 自动打开（需先在工具设置中开启服务端口）：
   ```bat
   "D:\Program Files\微信web开发者工具\cli.bat" open --project "D:\medical-qa\medical-qa-miniprogram"
   ```
   > 改了 `src/` 下 Vue 源码后需重新执行 `npm run build:mp-weixin`，再在开发者工具点「编译 / 重新导入」；改 `project.config.json` 后建议关闭项目再重新导入以生效。

> 真机预览：「我的 → 服务地址设置」填局域网 IP + 8088（如 `http://192.168.1.10:8088`，会自动补 `/api/v1`），保存在本地 storage，由 `utils/storage.js` 的 `getApiBaseUrl()` 覆盖默认值；或修改 `src/utils/constants.js` 的 `API_BASE_URL`。正式环境还需在小程序管理后台配置 request 合法域名。

## 四、与后端联调

后端使用 Docker 全栈（网关 `http://localhost:8088`，启动方式见仓库根 `README.md` 与 `D:/medical-qa/README.md`），小程序端通过 `/api/v1/knowledge/public/*`、`/api/v1/ai/*`、`/api/v1/system/health` 访问，默认配置已指向 8088，无需改代码。

`src/services/request.js` 封装 `uni.request`（`ApiError` 携带业务码、可覆盖 baseURL、错误码中文提示），统一解包后端 `{ code, message, data }`；`src/services/api.js` 分三组接口：

| 小程序功能 | 后端接口 |
|---|---|
| 首页服务状态 | `GET /api/v1/system/health` |
| AI 智能问答 | `POST /api/v1/ai/chat` |
| 历史问答 / 会话详情 / 删除会话 | `GET /api/v1/ai/history`、`GET/DELETE /api/v1/ai/session/{id}` |
| 首页分类树、百科分类 tab | `GET /api/v1/knowledge/public/categories?categoryType=` |
| 首页推荐、百科主题词、知识检索 | `GET /api/v1/knowledge/public/search?keyword=&categoryType=&pageNum=&pageSize=` |
| 知识详情、问答参考资料跳转 | `GET /api/v1/knowledge/public/document/{id}` |

三个 C 端公开接口**免认证且强制白名单过滤**（`v_rag_eligible_chunks` 视图），只返回审核通过 + 已发布 + 有效期内 + 启用分类的知识。`src/services/knowledge.js` 负责分类树拍平、主题词并发检索去重、推荐按文档去重与百科统一加载；后端不可达或该分类暂无已发布知识时，页面回退到 `src/utils/constants.js` 的科普示例数据并显示「示例数据」提示（`FALLBACK_NOTICE`），不会把示例伪装成已审核内容。

问答页的 `references[].documentId` 是第三阶段真实语义检索返回的雪花 ID，点「查看原文」可直接打开知识详情页。

## 五、页面结构

| 页面 | 路径 | 主要功能 |
|---|---|---|
| 首页 | `pages/index/index` | 健康知识搜索、AI 问答入口、热门问题、疾病/药品/检查分类、科普文章推荐、后端连通状态 |
| 智能问答 | `pages/chat/chat` | 连续对话、参考资料展开、科普声明、紧急症状提示、重新提问、回答评价、历史会话切换 |
| 疾病百科 | `pages/disease/disease` | 6 类疾病分类筛选、简介/症状科普/预防/就医知识、参考资料 |
| 药品百科 | `pages/drug/drug` | 名称、分类、用途、说明书知识、注意事项、禁忌、资料来源 |
| 检查检验百科 | `pages/examination/examination` | 检查目的、准备、流程、常见指标含义、参考资料 |
| 个人中心 | `pages/mine/mine` | 历史问答、知识检索、收藏列表面板（可跳详情/清空）、意见反馈（本地保存）、服务地址设置、隐私政策、用户协议、关于我们、收藏/搜索统计 |
| 知识检索 | `pages/search/search` | 关键词检索、分类类型筛选、分页上拉加载、最近搜索、结果卡片（摘要/来源/版本/页码）、收藏、跳详情 |
| 知识详情 | `pages/detail/detail` | 文档元信息、章节切片展开全文、资料链接复制、收藏、向 AI 提问、来源追溯与科普声明 |

复用组件：`components/KnowledgeCard.vue`（可展开字段 + 可追溯来源 + 查看原文/收藏 + 示例数据标记）、`components/StateView.vue`（加载/空态/失败重试）。

目录：

```text
medical-qa-miniprogram/
├── package.json / vite.config.js / index.html
├── src/
│   ├── main.js / App.vue / manifest.json / pages.json / uni.scss
│   ├── pages/{index,chat,disease,drug,examination,mine,search,detail}/
│   ├── components/{KnowledgeCard.vue,StateView.vue}
│   ├── services/{request.js,api.js,knowledge.js}
│   ├── utils/{constants.js,format.js,storage.js}
│   └── static/
└── dist/build/{mp-weixin,h5}/     # 构建产物
```

## 六、医疗安全约束（前端落实）

- 所有页面展示科普用途声明；问答回答携带后端返回的 `disclaimer`；
- 药品百科明确「不推荐处方药、不给出剂量、不调整用药方案」；
- 检查百科明确「不得仅根据单项指标判断疾病」；
- 紧急症状命中后端规则时展示 120/急诊提示 `notice`；
- 前端不写入任何 API Key，不采集姓名/身份证/病历等敏感信息；
- 后端另有输入检测、输出检测、脱敏与异常拒答，前端不单独承担安全责任；
- 百科/检索/详情/推荐统一走 C 端公开接口的白名单过滤（已发布 + 审核通过 + 有效期内），回退示例数据时强制标注「示例数据」。

## 七、与需求文档的技术选型差异（修正方案）

需求文档 3.2 原定「微信原生小程序（WXML/WXSS/JS）」；按本次要求改为 **uni-app (Vue3 + Vite)**：

- 编译产物仍是标准微信原生小程序代码，运行时无额外框架依赖，不影响微信合规审核；
- 与 Vue3 管理后台技术栈统一，支持后续一套代码扩展 H5 / 其他小程序端；
- 页面目录（`pages/index`、`chat`、`disease`、`drug`、`examination`、`mine`）与文档第四章目录结构保持一致，仅增加 uni-app CLI 约定的 `src/` 层级；
- 原 `medical-qa-miniprogram/{components,services,utils}` 目录语义保留，迁入 `src/` 下。

## 八、联调验收记录（本次）

在便携 PostgreSQL 16.16 + pgvector 0.8.7 + 语义版后端 jar（8080）+ H5 预览服务（5174）真实环境执行：

| 项 | 结果 |
|---|---|
| `npm run build:mp-weixin` / `npm run build:h5` | 均 DONE Build complete；`app.json` 注册 8 页面 + 3 tabBar，产物含 2 组件、3 个 services、3 个 utils |
| H5 dev 按需编译 SFC | 首页 / 详情页编译成功 |
| 小程序端接口链路 | **30 项 30 PASS / 0 FAIL**：健康检查、分类树 4 根/10 节点全 ENABLED、根节点 documentCount=3、分类过滤、关键词检索与分页不重复、可追溯字段与声明、缺参数返回 400、文档详情 6 章节、检索摘要与详情来源一致、不存在文档返回 3003、疾病百科主题词聚合命中、首页推荐按文档去重 3 篇、AI 问答引用 3 个真实雪花 ID 且可打开详情、历史接口可用、产物与前端无密钥安全检查 |

> 当前真实库中 3 篇已发布文档均属 `DISEASE` 分类，药品 / 检查百科主题词命中 0 条，页面按设计回退示例数据并标注；在管理后台发布对应分类文档后，无需改前端代码即可自动展示真实知识。

## 九、视觉素材（design/ 与 src/static/）

小程序内所有图标、插画、头像均由 `design/svg/*.svg` 矢量源文件生成，统一「清爽医疗蓝」风格（主色 `#2F7CF6`、24 网格线性图标、圆角端点），共 28 个 PNG、约 250KB：

| 目录 | 内容 | 规格 |
|---|---|---|
| `src/static/tabbar/` | 首页 / 智能问答 / 我的，常态线性灰 + 选中填充蓝 | 81×81 PNG |
| `src/static/icons/cat-*.png` | 疾病百科（心电心脏）/ 药品百科（胶囊）/ 检查检验（试管） | 144×144 PNG，96rpx 显示 |
| `src/static/icons/m-*.png` | 个人中心 8 个菜单线性图标 | 72×72 PNG |
| `src/static/icons/{star,star-on,chat,search}.png` | 收藏星标、向 AI 提问、继续检索 | 72×72 PNG |
| `src/static/images/hero-illustration.png` | 首页 Hero 右上角主视觉（透明底） | 480×480 PNG |
| `src/static/images/{ai-avatar,avatar-user,avatar-default}.png` | AI 助手头像 / 用户气泡头像 / 未登录默认头像 | 128×128 PNG |
| `src/static/images/{empty,error}.png` | StateView 空白态 / 错误态插画（透明底） | 360×280 PNG |
| `src/static/images/logo.png` | 应用 Logo（备用：小程序头像 / 启动页 / 关于页） | 512×512 PNG |

修改素材：编辑 `design/svg/*.svg` 后执行：

```bash
cd design && npm install && npm run render   # 重新导出到 src/static/，再 npm run build:mp-weixin
```

设计稿预览：直接用浏览器打开 `design/preview-standalone.html`（单文件、图片已内嵌），可查看页面效果模拟、素材清单与使用位置对照；`design/preview.html` 为引用 `src/static` 的源文件版。
