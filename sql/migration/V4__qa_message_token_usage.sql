-- V4: qa_message 增加真实大模型 Token 用量字段（幂等，可重复执行）
-- 背景：接入 DeepSeek 后解析 /chat/completions 返回的 usage，落库用于管理端 Token 消耗统计。
-- 历史消息对应字段为 NULL，统计服务自动回退到正文估算，无需回填历史数据。
ALTER TABLE qa_message ADD COLUMN IF NOT EXISTS prompt_tokens BIGINT;
ALTER TABLE qa_message ADD COLUMN IF NOT EXISTS completion_tokens BIGINT;
ALTER TABLE qa_message ADD COLUMN IF NOT EXISTS total_tokens BIGINT;
ALTER TABLE qa_message ADD COLUMN IF NOT EXISTS model VARCHAR(64);
