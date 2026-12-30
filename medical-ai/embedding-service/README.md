# 本地中文语义 Embedding 服务

第三阶段「换成语义模型」的本地推理后端：用 **BAAI/bge-small-zh-v1.5**（ONNX，512 维）替代 1536 维离线哈希向量，提供 OpenAI 兼容 `/v1/embeddings`，后端无需云端密钥即可获得真实语义向量。

## 1. 安装与启动

```bash
cd medical-ai/embedding-service
pip install -r requirements.txt
python download_model.py                 # 从 hf-mirror 下载约 95MB 模型到 ./model
export EMBEDDING_SERVICE_TOKEN="$(python -c 'import secrets; print(secrets.token_hex(24))')"
python -m uvicorn app:app --host 127.0.0.1 --port 8090
```

> `EMBEDDING_SERVICE_TOKEN` 为必填项：未设置时进程拒绝启动（fail-closed）。以 Docker 部署时由
> `deploy/docker/.env` 的 `EMBEDDING_API_KEY` 注入，并同时作为知识库服务的 `api-key`，两侧必须一致。

验证：

```bash
curl http://127.0.0.1:8090/health
# {"status":"ok","model":"BAAI/bge-small-zh-v1.5","dimension":512,"backend":"onnxruntime",...}

curl -X POST http://127.0.0.1:8090/v1/embeddings \
  -H "Content-Type: application/json" \
  -H "Authorization: Bearer $EMBEDDING_SERVICE_TOKEN" \
  -d '{"model":"BAAI/bge-small-zh-v1.5","input":"什么是高血压"}'
# 未带令牌 / 令牌不符返回 401
```

环境变量：`MODEL_DIR`（模型目录）、`EMBEDDING_SERVICE_TOKEN`（**必填** Bearer 校验）、`EMBEDDING_MODEL_NAME`（仅影响返回名称）。

## 2. 后端对接

`application.yml` 已默认配置：

```yaml
medical.ai.embedding:
  provider: openai-compatible
  dimension: 512
  openai:
    base-url: http://127.0.0.1:8090/v1
    api-key: ${EMBEDDING_API_KEY}   # 与 deploy/docker/.env 同源
    model: BAAI/bge-small-zh-v1.5
```

切换模型必须同时做三件事，否则回填会报 `3101 维度不一致`：

1. 执行 `sql/migration/V3__embedding_semantic_512.sql`（把 `vector(1536)` 改为 `vector(512)`，重建 HNSW 索引，重置回填队列）；
2. 配置 `medical.ai.embedding.dimension` 与新模型维度一致；
3. 调用 `POST /api/v1/knowledge/vectorization/reindex` 全量重建向量。

也可改 `EMBEDDING_BASE_URL` / `EMBEDDING_API_KEY` / `EMBEDDING_MODEL` / `EMBEDDING_DIMENSION` 接入任意 OpenAI 兼容云端 Embedding API（如 1536 维 `text-embedding-3-small`，此时不要执行 V3，保持 V1 的 `vector(1536)`）。

## 3. 实现说明

- `tokenizers` 加载 HF `tokenizer.json`，自动补 `[CLS]/[SEP]` 并截断到 512 token；
- `onnxruntime` CPU 推理，取 `last_hidden_state` 的 CLS 位（BGE 官方 pooling 方式），L2 归一化；
- 入库向量与查询向量走同一个服务与模型，保证向量空间一致；
- 相同文本的向量有 LRU 缓存，避免重复推理；
- 模型权重不入库（`.gitignore` 忽略 `embedding-service/model/`），由 `download_model.py` 复现。
