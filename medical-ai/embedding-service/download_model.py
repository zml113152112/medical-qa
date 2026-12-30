"""下载本地语义 Embedding 模型（BAAI/bge-small-zh-v1.5 ONNX，约 95MB）。

国内网络使用 hf-mirror 镜像；可用 MODEL_DIR 指定目标目录，HF_ENDPOINT 指定镜像。
    python download_model.py
    MODEL_DIR=D:/models/bge-small-zh python download_model.py
"""

import os
import urllib.request
from pathlib import Path

REPO = "Qdrant/bge-small-zh-v1.5"
ENDPOINT = os.getenv("HF_ENDPOINT", "https://hf-mirror.com").rstrip("/")
MODEL_DIR = Path(os.getenv("MODEL_DIR", str(Path(__file__).parent / "model")))
FILES = [
    "config.json",
    "tokenizer.json",
    "tokenizer_config.json",
    "special_tokens_map.json",
    "vocab.txt",
    "ort_config.json",
    "model_optimized.onnx",
]


def download(name: str) -> None:
    target = MODEL_DIR / name
    if target.exists() and target.stat().st_size > 0:
        print(f"[skip] {name} ({target.stat().st_size} bytes)")
        return
    url = f"{ENDPOINT}/{REPO}/resolve/main/{name}"
    print(f"[get ] {url}")
    with urllib.request.urlopen(url, timeout=600) as resp, open(target, "wb") as f:
        while True:
            chunk = resp.read(1024 * 256)
            if not chunk:
                break
            f.write(chunk)
    print(f"[done] {name} ({target.stat().st_size} bytes)")


if __name__ == "__main__":
    MODEL_DIR.mkdir(parents=True, exist_ok=True)
    for f in FILES:
        download(f)
    print(f"模型就绪：{MODEL_DIR}")
