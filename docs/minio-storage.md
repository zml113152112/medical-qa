# MinIO 知识库文档对象存储

本目录的 MinIO 用于保存知识库上传的原始文档（PDF / Word / TXT / HTML / Excel），数据库 `medical_document_file.storage_path` 只存对象定位符，二进制不入库。

## 1. 组件与端口

| 项目 | 值 |
|---|---|
| 服务端 | Docker 容器 `minio/minio`（`RELEASE.2025-09-07T16-13-09Z`，AGPL v3 开源版；原生版 `bin\minio` 已移除） |
| 数据卷 | 命名卷 `minio-data`（挂载到容器 `/data`，不再使用宿主 `data\minio` 目录） |
| S3 API | `http://localhost:9000`（容器内 `http://minio:9000`） |
| 控制台 | `http://localhost:9001` |
| Bucket | `medical-knowledge`（后端首次上传自动创建） |
| 默认凭据 | `deploy\docker\.env` 中 `MINIO_ROOT_USER` / `MINIO_ROOT_PASSWORD`（`MINIO_ACCESS_KEY` / `MINIO_SECRET_KEY`） |

> MinIO 2026 新版已改为商业许可（运行报 `No license is installed`），因此锁定最后一个 **AGPL v3 开源版 `RELEASE.2025-09-07T16-13-09Z`**（Docker 镜像与本机 `minio-data` 卷一致）。

## 2. 后端接入

后端新增 `KnowledgeObjectStorage` 抽象与两个条件装配实现：

- `local`：`medical.knowledge.upload.storage=local`，写 `data/knowledge/yyyyMM/<sha256>.<ext>`（默认回退）
- `minio`：`medical.knowledge.upload.storage=minio`，写 `minio://medical-knowledge/yyyyMM/<sha256>.<ext>`，通过 MinIO Java SDK（S3 兼容）读写

配置项集中在 `application.yml` 的 `medical.knowledge.minio.*`，由 `deploy\docker\.env` 经 compose 注入 knowledge-service 容器：

| 环境变量 | 说明 |
|---|---|
| `KNOWLEDGE_STORAGE` | `minio` 或 `local` |
| `MINIO_ENDPOINT` | S3 地址，本地 `http://127.0.0.1:9000`，Docker 内 `http://minio:9000` |
| `MINIO_ACCESS_KEY` / `MINIO_SECRET_KEY` | MinIO 根账号 / 密码 |
| `MINIO_BUCKET` | 桶名，默认 `medical-knowledge` |
| `MINIO_REGION` | 默认 `us-east-1` |

内容寻址按「月份/文件 SHA-256 + 扩展名」去重，重复上传同一文件不会重复占用空间。`MinioObjectStorage.read()` 同时兼容历史 `local` 绝对路径，因此切换存储后端后旧文档仍可正常解析和切片。

## 3. 迁移已有本地文档

若此前已用 `local` 模式上传过文档，切到 `minio` 后执行（幂等，可重复运行）：

```bat
node "%~dp0scripts\migrate-files-to-minio.js"
```

脚本会读取 `medical_document_file` 表，把本地文件按内容哈希 PUT 到 MinIO，成功后才把 `storage_path` 改为 `minio://...` 且 `storage_type='MINIO'`；已经是 MinIO 的记录自动跳过。

## 4. 启停与验收

- 启动：`双击 D:\medical-qa\Docker启动.bat`（或 `cd deploy\docker && docker compose up -d`），MinIO 容器与 `minio-data` 卷随 Docker 全栈运行。
- 全链路验收：`node D:\medical-qa\scripts\verify-minio.js`，覆盖健康检查、存量迁移、S3 对象存在性、真实上传→解析→审核→发布→向量化回填，并自动清理测试文档。

## 5. 运维提示

- 控制台可查看桶内对象、容量与下载原始文件：`http://localhost:9001`。
- 备份：备份 `minio-data` 命名卷（如 `docker run --rm -v medical-qa_minio-data:/data -v D:/medical-qa/data:/backup alpine tar czf /backup/minio-data.tgz -C /data .`，卷名以 `docker volume ls` 为准）并同时备份 PostgreSQL 数据卷，两者缺一不可。
- 生产上线前务必修改 `deploy\docker\.env` 中的 `MINIO_ROOT_PASSWORD`（及数据库、管理后台密码）。
