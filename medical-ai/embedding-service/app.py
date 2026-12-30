"""本地中文语义 Embedding 服务（OpenAI 兼容 /v1/embeddings）。

模型：BAAI/bge-small-zh-v1.5 ONNX（Qdrant/bge-small-zh-v1.5 导出），512 维，
用 onnxruntime CPU 推理 + tokenizers 分词，CLS pooling 后 L2 归一化。
后端 medical.ai.embedding.provider=openai-compatible 时直接对接本服务，
无需任何云端 API 密钥。

启动：
    python -m uvicorn app:app --host 127.0.0.1 --port 8090
环境变量：
    MODEL_DIR    模型目录（默认 ./model，需含 model_optimized.onnx 与 tokenizer.json）
    EMBEDDING_SERVICE_TOKEN  必填，Bearer 令牌校验（未配置时进程拒绝启动，fail-closed）
"""

import hmac
import os
import threading
from functools import lru_cache
from pathlib import Path

import numpy as np
import onnxruntime as ort
from fastapi import FastAPI, Header, HTTPException
from pydantic import BaseModel
from tokenizers import Tokenizer

MODEL_NAME = os.getenv("EMBEDDING_MODEL_NAME", "BAAI/bge-small-zh-v1.5")
MODEL_DIR = Path(os.getenv("MODEL_DIR", str(Path(__file__).parent / "model")))
MAX_LENGTH = 512
EXPECTED_DIM = 512
SERVICE_TOKEN = os.getenv("EMBEDDING_SERVICE_TOKEN", "").strip()
if not SERVICE_TOKEN:
    raise RuntimeError(
        "EMBEDDING_SERVICE_TOKEN 未配置：本服务暴露推理接口，必须显式设置非空令牌"
        "（需与知识库服务 medical.ai.embedding.openai.api-key / EMBEDDING_API_KEY 保持一致）"
    )

app = FastAPI(title="medical-qa local embedding service", version="1.0.0")

_session = None
_tokenizer = None
_input_names = None
_output_names = None
_lock = threading.Lock()


def _load():
    """延迟加载 ONNX 会话与分词器（首次请求时执行，进程内复用）。"""
    global _session, _tokenizer, _input_names, _output_names
    if _session is not None:
        return
    with _lock:
        if _session is not None:
            return
        onnx_path = MODEL_DIR / "model_optimized.onnx"
        tok_path = MODEL_DIR / "tokenizer.json"
        if not onnx_path.exists() or not tok_path.exists():
            raise RuntimeError(f"模型文件缺失，请先执行 python download_model.py（目录 {MODEL_DIR}）")
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = max(1, min(4, os.cpu_count() or 1))
        _session = ort.InferenceSession(str(onnx_path), opts, providers=["CPUExecutionProvider"])
        _input_names = {i.name for i in _session.get_inputs()}
        _output_names = [o.name for o in _session.get_outputs()]
        _tokenizer = Tokenizer.from_file(str(tok_path))
        if hasattr(_tokenizer, "enable_truncation"):
            _tokenizer.enable_truncation(max_length=MAX_LENGTH)
        print(f"[embedding] loaded {MODEL_NAME} from {MODEL_DIR}, inputs={sorted(_input_names)}, "
              f"outputs={_output_names}", flush=True)


@lru_cache(maxsize=512)
def _embed_one(text: str) -> tuple:
    """单条文本 -> 归一化后的 512 维语义向量（缓存命中不再推理）。"""
    _load()
    encoding = _tokenizer.encode(text or "", add_special_tokens=True)
    ids = np.asarray([encoding.ids], dtype=np.int64)
    mask = np.asarray([encoding.attention_mask], dtype=np.int64)
    feed = {}
    if "input_ids" in _input_names:
        feed["input_ids"] = ids
    if "attention_mask" in _input_names:
        feed["attention_mask"] = mask
    if "token_type_ids" in _input_names:
        feed["token_type_ids"] = np.zeros_like(ids)
    outputs = _session.run(None, feed)
    hidden = outputs[0]  # [1, seq, hidden] 或 [1, hidden]
    if hidden.ndim == 3:
        vec = hidden[0, 0, :]  # BGE 官方 CLS pooling
    else:
        vec = hidden[0, :]
    vec = np.asarray(vec, dtype=np.float32)
    norm = float(np.linalg.norm(vec))
    if norm > 0:
        vec = vec / norm
    if vec.shape[0] != EXPECTED_DIM:
        raise RuntimeError(f"模型输出维度 {vec.shape[0]} 与预期 {EXPECTED_DIM} 不一致")
    return tuple(float(x) for x in vec)


class EmbeddingRequest(BaseModel):
    model: str | None = None
    input: str | list[str] | None = None
    encoding_format: str | None = None


def _require_token(authorization: str | None) -> None:
    """校验 Bearer 令牌（fail-closed；常量时间比较，scheme 不区分大小写）。"""
    if not authorization:
        raise HTTPException(status_code=401, detail="missing bearer token",
                            headers={"WWW-Authenticate": "Bearer"})
    scheme, _, provided = authorization.partition(" ")
    provided = provided.strip()
    if scheme.lower() != "bearer" or not provided:
        raise HTTPException(status_code=401, detail="invalid authorization header",
                            headers={"WWW-Authenticate": "Bearer"})
    if not hmac.compare_digest(provided, SERVICE_TOKEN):
        raise HTTPException(status_code=401, detail="invalid token",
                            headers={"WWW-Authenticate": "Bearer"})


@app.get("/health")
def health():
    try:
        _load()
        return {"status": "ok", "model": MODEL_NAME, "dimension": EXPECTED_DIM,
                "backend": "onnxruntime", "model_dir": str(MODEL_DIR)}
    except Exception as e:
        return {"status": "error", "model": MODEL_NAME, "detail": str(e)}


@app.post("/v1/embeddings")
def embeddings(req: EmbeddingRequest, authorization: str | None = Header(default=None)):
    _require_token(authorization)
    if req.input is None:
        raise HTTPException(status_code=400, detail="input is required")
    texts = [req.input] if isinstance(req.input, str) else list(req.input)
    if not texts:
        raise HTTPException(status_code=400, detail="input must not be empty")
    try:
        data = [{"object": "embedding", "index": i, "embedding": list(_embed_one(t))}
                for i, t in enumerate(texts)]
    except Exception as e:
        raise HTTPException(status_code=503, detail=f"embedding failed: {e}")
    return {"object": "list", "data": data, "model": req.model or MODEL_NAME,
            "usage": {"prompt_tokens": 0, "total_tokens": 0}}


@app.on_event("startup")
def warmup():
    _load()
