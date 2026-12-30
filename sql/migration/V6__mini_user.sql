-- =============================================================
-- V6：小程序用户（微信登录 openid / 公开资料 / 手机号 / 启停状态）
-- 1) 新增 mini_user（C 端用户，与后台 sys_user 分离；小程序令牌独立存 Redis medical:mini:token:*）
-- 2) 仅保存科普服务所需的最小信息：openid、昵称、头像、性别、省市、手机号、平台、登录统计
-- 3) 不保存微信 session_key、身份证号、病历等敏感信息
-- 幂等：可重复执行（IF NOT EXISTS / ON CONFLICT）
-- =============================================================

CREATE TABLE IF NOT EXISTS mini_user (
    id              BIGINT       PRIMARY KEY,
    openid          VARCHAR(64)  NOT NULL,
    unionid         VARCHAR(64),
    nickname        VARCHAR(64),
    avatar_url      VARCHAR(512),
    -- 0 未知 / 1 男 / 2 女（微信公开资料 gender 语义）
    gender          SMALLINT     NOT NULL DEFAULT 0,
    province        VARCHAR(64),
    city            VARCHAR(64),
    phone           VARCHAR(32),
    -- mp-weixin 微信小程序 / h5 演示预览
    platform        VARCHAR(16)  NOT NULL DEFAULT 'mp-weixin',
    status          VARCHAR(16)  NOT NULL DEFAULT 'ENABLED',
    login_count     INT          NOT NULL DEFAULT 0,
    last_login_time TIMESTAMP,
    create_time     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_mini_user_gender CHECK (gender IN (0, 1, 2)),
    CONSTRAINT ck_mini_user_status CHECK (status IN ('ENABLED', 'DISABLED'))
);
COMMENT ON TABLE mini_user IS '小程序用户（C 端）：微信 openid 唯一标识，保存昵称/头像/性别/地区/手机号等有限公开资料';
COMMENT ON COLUMN mini_user.openid IS '微信小程序 openid（jscode2session 获取；开发模式为 dev_ 前缀的伪 openid）';
COMMENT ON COLUMN mini_user.unionid IS '微信开放平台 unionid（绑定开放平台时返回，可空）';
COMMENT ON COLUMN mini_user.status IS 'ENABLED 正常 / DISABLED 停用（停用后小程序令牌立即失效）';

CREATE UNIQUE INDEX IF NOT EXISTS uk_mini_user_openid ON mini_user (openid);
CREATE INDEX IF NOT EXISTS idx_mini_user_unionid ON mini_user (unionid);
CREATE INDEX IF NOT EXISTS idx_mini_user_status ON mini_user (status, create_time DESC);
CREATE UNIQUE INDEX IF NOT EXISTS uk_mini_user_phone ON mini_user (phone) WHERE phone IS NOT NULL;
