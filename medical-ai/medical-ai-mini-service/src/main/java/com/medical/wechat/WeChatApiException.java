package com.medical.wechat;

import lombok.Getter;

/**
 * 微信开放接口返回的业务错误（errcode != 0）。
 * 消息中不包含 AppSecret / access_token / session_key 等敏感信息。
 */
@Getter
public class WeChatApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int errcode;

    public WeChatApiException(int errcode, String errmsg) {
        super("errcode=" + errcode + ", errmsg=" + errmsg);
        this.errcode = errcode;
    }

    /** access_token 无效 / 过期（40001 invalid credential / 40014 invalid access_token / 42001 expired） */
    public boolean isTokenInvalid() {
        return errcode == 40001 || errcode == 40014 || errcode == 42001;
    }
}
