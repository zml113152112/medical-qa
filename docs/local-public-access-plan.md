# 本地部署公网访问方案（Tailscale 组网）

> 更新：2026-12-26 · 适用条件：**没有域名、没有公网 IP、没有云服务器**，只给自己 / 团队成员（愿意装客户端）访问。
> 结论：用 **Tailscale 把本机与团队设备组成虚拟局域网**，成员从 tailnet 内用浏览器访问 `http://<本机 Tailscale IP>:5173`（管理端）、`:5174`（H5 问答），底层仍走现有 Nginx → 8088 网关链路。不开路由器端口、不买服务器、不改现有业务代码。

## 1. 方案结论

| 维度 | Tailscale（推荐） |
|---|---|
| 费用 | 免费（Personal 计划：最多 3 个用户、100 台设备） |
| 需要什么 | 本机 + 每个访问者设备各装一次客户端，登录同一 tailnet |
| 入站端口 | **0 个**：所有设备主动出站建立 WireGuard 加密隧道，公网扫描不到服务 |
| 访问地址 | `http://<本机 Tailscale IP>:5173 / :5174 / :8088`（重启不变） |
| 加密 | WireGuard 端到端；P2P 打洞直连时不经过第三方，打洞失败自动走 DERP 中继 |
| 对现有架构影响 | 无：5173/5174 的 Nginx 继续把 `/api/` 反代到 `gateway:8088`，鉴权、限流、熔断全部照旧 |
| 局限 | 机器关机/休眠时不可达；免费版仅 3 个用户；国内偶尔打洞失败时走海外中继延迟较高 |

### 备选方案对比

| 方案 | 成本 | 访问方是否装客户端 | 是否需要域名/服务器 | 适用 |
|---|---|---|---|---|
| **Tailscale 组网** | 免费 | 需要（一次登录） | 都不需要 | 自己/团队，最安全，本次推荐 |
| ZeroTier 组网 | 免费（25 设备） | 需要 | 都不需要 | 团队人数超过 3 人时替换 Tailscale |
| Cloudflare Tunnel + Access | 域名约 30–80 元/年 | **不需要**，浏览器收邮箱验证码 | 需要域名 | 成员不愿装客户端；国内晚高峰有波动 |
| 国内 VPS + frp | 约 24–50 元/月 + 域名 + 备案 | 不需要 | 需要 VPS + 域名 | 面向国内公众长期正式使用 |
| cpolar / 花生壳 / natapp | 免费版限速 1–4Mbps、限流量 | 不需要 | 都不需要 | 临时几天给人看，长期要付费 |

> 说明：Cloudflare 临时隧道（`cloudflared tunnel --url http://127.0.0.1:5173`）不用注册即可得到 `https://xxx.trycloudflare.com`，但域名每次重启都变、有 200 并发上限、不支持 SSE、无 SLA，只适合演示，不适合作为团队固定入口。

## 2. 访问拓扑

```
成员手机 / 电脑（装 Tailscale，登录同一 tailnet）
        │  WireGuard 加密隧道（P2P 直连优先，失败走 DERP 中继）
        ▼
本机 Windows（Tailscale IP 100.x.y.z，开机自启服务）
        ├── :5173 medical-qa-admin-web（Nginx）── /api/ ─┐
        ├── :5174 medical-qa-h5-web（Nginx）─── /api/ ──┤──► gateway:8088（容器网络内）
        └── :8088 medical-qa-gateway（API / Swagger）───┘
```

- 成员的请求只进入 tailnet 虚拟网卡，再落到本机监听的 `5173 / 5174 / 8088`，与现在 `localhost` 访问完全等价。
- 公网上的其他设备没有加入 tailnet，无法访问 `100.64.0.0/10` 网段地址（该网段本身不可在公网路由）。

## 3. 落地步骤

### 3.1 本机（服务端）

1. 在桌面**以管理员身份运行** `scripts\setup-tailscale-access.bat`（会弹 UAC，自动完成：安装 → `tailscale up` 登录 → 输出访问地址）。
2. 浏览器会打开 Tailscale 登录页，用 Google / Microsoft / GitHub / 邮箱注册或登录；登录完成后脚本继续执行并打印本机 `100.x.y.z`。
3. 运行 `node scripts\verify-tailscale-access.js`，4 个入口应全部 `PASS`。
4. Tailscale 安装后作为 Windows 服务开机自启并保持登录，**不需要**一直开着 bat 或终端；但**电脑休眠/关机时访问会中断**（建议需要 7×24 可用时在电源设置里关闭睡眠）。

手动等价命令（已装过客户端时）：

```powershell
winget install --exact --id Tailscale.Tailscale --accept-package-agreements --accept-source-agreements
& "C:\Program Files\Tailscale\tailscale.exe" up
& "C:\Program Files\Tailscale\tailscale.exe" ip -4
```

### 3.2 团队成员（访问端）

1. 你在 Tailscale 管理台 `https://login.tailscale.com/admin/users` → **Invite** 邀请成员邮箱（或让成员用同一账号登录）。
2. 成员在自己的电脑/手机安装 Tailscale 客户端（Windows / macOS / iOS / Android 均有，应用商店搜 Tailscale），登录后即加入同一 tailnet。
3. 浏览器打开（`100.x.y.z` 换成第 3.1 步打印的本机地址）：
   - 管理端：`http://100.x.y.z:5173/`（账号密码见 `docs/access-urls.md`）
   - H5 问答：`http://100.x.y.z:5174/`
   - 网关健康检查：`http://100.x.y.z:8088/api/v1/system/health`
4. 成员在外网（4G/5G、家里宽带、出差）都能访问，前提是 Tailscale 客户端处于已连接状态（桌面端可勾选“Unattended mode / 开机自动连接”）。

### 3.3 可选：更短的地址与 HTTPS

- **MagicDNS**（管理台开启后）：同 tailnet 内可直接用 `http://<设备名>:5173` 代替 IP。
- **tailnet 内 HTTPS**（可选，需要证书能力时）：本机执行 `tailscale serve --bg 5173`，得到 `https://<设备名>.<tailnet>.ts.net`；仅 tailnet 成员可访问。
  > 不要执行 `tailscale funnel`：Funnel 会把本机端口暴露给整个公网，与本方案“仅团队访问”的目标相反。

## 4. 安全收敛（重要，建议上线前完成）

目前 Docker 容器的端口映射均为 `0.0.0.0` 绑定（[docker-compose.yml](../deploy/docker/docker-compose.yml) 用 `${PORT_*}` 控制）。加入 tailnet 后，**所有 tailnet 成员都能直连这些端口**，请按下面收敛：

| 端口 | 服务 | 现状 | 建议 |
|---|---|---|---|
| 5173 / 5174 | admin-web / h5-web | `0.0.0.0` | **保留**（tailnet 访问入口） |
| 8088 | gateway（有鉴权 + 限流 + 熔断） | `0.0.0.0` | **保留**（成员直连 API/Swagger）；如需最小暴露可改 `127.0.0.1`，仅经前端 Nginx 访问 |
| 5432 | PostgreSQL | `0.0.0.0` | **改 `127.0.0.1`**（防直连库） |
| 6379 | Redis（无密码） | `0.0.0.0` | **改 `127.0.0.1`**（最高优先级） |
| 9200 / 5601 | Elasticsearch / Kibana（无登录） | `0.0.0.0` | **改 `127.0.0.1`** |
| 8848 / 9848 / 8849 | Nacos（控制台免登录） | `0.0.0.0` | **改 `127.0.0.1`** |
| 9000 / 9001 | MinIO API / 控制台 | `0.0.0.0` | **改 `127.0.0.1`** |
| 8090 | embedding 语义向量服务 | `0.0.0.0` | **改 `127.0.0.1`** |
| 3000 / 2222 / 8095 / 50000 | Gitea / Jenkins | 已是 `127.0.0.1` | 保持；不要为省事改 `0.0.0.0` |

改法：在 `deploy/docker/docker-compose.yml` 对应的 `ports:` 前加 `127.0.0.1:`，例如

```yaml
# 改前
- "${PORT_POSTGRES:-5432}:5432"
# 改后
- "127.0.0.1:${PORT_POSTGRES:-5432}:5432"
```

然后 `docker compose up -d` 重建对应容器。**不会影响**：本机 `localhost` 访问、容器之间通过 Docker 网络互通（Nginx → gateway、服务 → PG/Redis/ES/Nacos/MinIO 都不经过宿主机端口）、现有验收脚本；只会让局域网/tailnet 设备无法直连这些中间件。
> 本轮未改动 compose 文件；确认后可按该清单批量修改并做全量回归。

Tailscale 管理台补充建议：`Settings → Device approval` 开启设备审批（新设备需你批准）；成员离开团队时在管理台移除其设备。

## 5. 验证清单

| # | 验证项 | 操作 | 预期 |
|---|---|---|---|
| 1 | 客户端已登录 | `& "C:\Program Files\Tailscale\tailscale.exe" status` | 显示本机 `100.x.y.z`，`Logged in` |
| 2 | 本机 Tailnet 入口 | `node scripts\verify-tailscale-access.js` | 5173 页面、5174 页面、5173 `/api` 反代、8088 健康检查 全部 PASS |
| 3 | 手机 4G/5G 访问 | 手机关 WiFi 开 5G + Tailscale → 打开 `http://100.x.y.z:5173` | 管理端登录页正常显示，账号密码可登录 |
| 4 | 问答链路 | 打开 `http://100.x.y.z:5174` 提一个问题 | 页面正常加载；已配置 DeepSeek Key 时可出答案（未配置 Key 时返回 5001，与 localhost 一致） |
| 5 | 未授权设备不可达 | 一台没装 Tailscale 的电脑访问 `http://100.x.y.z:5173` | 连接超时（不可路由），不是 401/403 也不出现页面 |
| 6 | 网关策略仍生效 | `http://100.x.y.z:5173` 登录后调用接口；或直接访问 `http://100.x.y.z:8088` 未带令牌的业务接口 | 仍返回 401（鉴权未被绕过），高频请求仍返回 429 |

## 6. 常见问题与排查

| 现象 | 可能原因 | 处理 |
|---|---|---|
| 本机 `verify-tailscale-access.js` 失败且 Tailscale 显示已登录 | 容器端口绑定或未启动 | `docker ps` 确认 5173/5174/8088 在运行且 `PORTS` 为 `0.0.0.0:...`；`netstat -ano \| findstr :5173` 应看到 `0.0.0.0` 监听 |
| 本机脚本 4 项全 PASS，但手机/成员打不开 | Windows 防火墙拦截入站；成员未连接 Tailscale；不在同一 tailnet | 本机检查 Windows 防火墙允许 Docker Desktop Backend / 专用网络放行 5173、5174、8088；对方确认 Tailscale 已连接；管理台确认设备在同一 tailnet |
| `tailscale up` 卡住或登录页打不开 | 登录控制面网络不通 | 换手机热点重试；或先运行 `tailscale up --reset` 再重试 |
| 能打开但很慢、延迟上百毫秒 | 打洞失败，走了 DERP 中继 | 本机运行 `tailscale ping <成员IP>`：显示 `via DERP` 即中继；换网络/路由器后重试，直连即正常 |
| 重启电脑后访问不了 | 电脑睡眠/关机，或 Tailscale 服务未运行 | 电源设置关闭睡眠；`services.msc` 确认 `Tailscale` 服务运行；`tailscale status` 看是否已登录（登录态持久化） |
| 成员数超过 3 人无法邀请 | Tailscale Personal 免费版限制 3 用户 | 改用 ZeroTier（免费 25 设备）或买 Tailscale 套餐；或把访问集中到一台“跳板机”上 |

## 7. 若后续条件变化

| 变化 | 换用方案 | 要点 |
|---|---|---|
| 成员不想装客户端、愿意买域名 | **Cloudflare Tunnel + Access** | 域名托管到 Cloudflare；`cloudflared tunnel create` 建命名隧道，映射 `https://admin.你的域名 → http://127.0.0.1:5173`；Cloudflare Access 策略按邮箱发一次性验证码；仍无需公网 IP / 服务器；不暴露源站 |
| 面向国内公众长期使用 | **国内轻量云 + frp + Nginx** | 轻量服务器 2C2G（约 24–50 元/月）+ 域名（国内服务器 80/443 需 ICP 备案）；VPS 跑 `frps` + Nginx 终止 TLS，本机跑 `frpc` 只出站连 `frps:7000`；只放行 443，中间件按第 4 节全部改 `127.0.0.1` |
| 只是想临时给几个人看几天 | **cpolar / 花生壳 / natapp** | 免费版限速 1–4Mbps 且有流量/隧道数限制、需实名；适合临时演示，不建议长期挂业务 |
| 团队超过 3 人 | **ZeroTier** | 免费 25 台设备；成员加入同一个 16 位 Network ID，你在管理台勾选授权；访问 `http://<本机 ZeroTier 托管 IP>:5173` |

> 合规提示：家宽/本机自用与团队少量访问的组网调试无问题；若在中国大陆用宽带或穿透工具长期、公开对外提供网站服务，需按运营商条款与监管要求办理 ICP 备案，优先使用合规云服务器。

## 8. 相关文件

| 文件 | 说明 |
|---|---|
| `scripts/setup-tailscale-access.bat` | 一键安装 Tailscale、`tailscale up` 登录并打印访问地址（自动请求管理员权限） |
| `scripts/verify-tailscale-access.js` | 校验本机 Tailscale IP 与 4 个入口（5173/5174/5173 `/api`/8088）的 HTTP 连通性 |
| `deploy/docker/nginx/admin.conf`、`h5.conf` | 前端 Nginx 将 `/api/` 反代到 `gateway:8088`，方案沿用，无需修改 |
| `docs/access-urls.md` | 本机访问地址与账号密码（Tailscale 访问仅替换主机名为 `100.x.y.z`） |
