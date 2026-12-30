package com.medical.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.Setter;

/**
 * 统一 API 响应对象（通用返回实体，数据类型固定为 {@link Object}）。
 *
 * <p>所有 Controller 方法与全局异常处理统一返回本类型，前端可同时通过 {@code httpCode}
 * 判断 HTTP 语义状态、通过 {@code code} 判断业务响应码、通过 {@code data} 取业务数据：</p>
 *
 * <pre>
 * {
 *   "httpCode": 200,      // HTTP 语义状态码：200/400/401/403/404/405/500
 *   "code": 200,          // 业务响应码（ResultCode，兼容既有前端判断）
 *   "success": true,      // 是否成功（code == 200）
 *   "message": "success",
 *   "data": { ... },      // 任意业务数据（Object）
 *   "timestamp": 1734940800000
 * }
 * </pre>
 *
 * <p>传输层统一为 HTTP 200（网关与拦截器同口径），错误由响应体中的 {@code httpCode}/{@code code} 区分；
 * 二进制流接口（如小程序头像读取）返回原始字节流，不套用本包装。</p>
 */
@Getter
@Setter
@JsonInclude(JsonInclude.Include.ALWAYS)
public class ApiResponse {

    /** HTTP 语义状态码 */
    private int httpCode;

    /** 业务响应码 */
    private int code;

    /** 是否成功（code == 200） */
    private boolean success;

    /** 提示信息 */
    private String message;

    /** 业务数据（任意类型） */
    private Object data;

    /** 服务端时间戳（毫秒） */
    private long timestamp;

    public ApiResponse() {
        this.timestamp = System.currentTimeMillis();
    }

    public ApiResponse(int httpCode, int code, String message, Object data) {
        this.httpCode = httpCode;
        this.code = code;
        this.success = code == ResultCode.SUCCESS.getCode();
        this.message = message;
        this.data = data;
        this.timestamp = System.currentTimeMillis();
    }

    public static ApiResponse ok() {
        return ok(null);
    }

    public static ApiResponse ok(Object data) {
        return new ApiResponse(200, ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMessage(), data);
    }

    public static ApiResponse ok(String message, Object data) {
        return new ApiResponse(200, ResultCode.SUCCESS.getCode(), message, data);
    }

    public static ApiResponse fail(ResultCode resultCode) {
        return fail(resultCode, resultCode.getMessage());
    }

    public static ApiResponse fail(ResultCode resultCode, String message) {
        int code = resultCode.getCode();
        return new ApiResponse(httpCodeOf(code), code, message, null);
    }

    public static ApiResponse fail(int code, String message) {
        return new ApiResponse(httpCodeOf(code), code, message, null);
    }

    /**
     * 业务响应码 → HTTP 语义状态码。
     * <ul>
     *   <li>200 → 200</li>
     *   <li>401 / 403 / 405 原样映射</li>
     *   <li>资源不存在类（404、3003、3012、3013、4004、4005、6004）→ 404</li>
     *   <li>服务/依赖异常类（500、4010、5001、3101~3103）→ 500</li>
     *   <li>其余业务与参数错误（1xxx / 2xxx / 3xxx / 6xxx）→ 400</li>
     * </ul>
     */
    public static int httpCodeOf(int code) {
        if (code == ResultCode.SUCCESS.getCode()) {
            return 200;
        }
        if (code == 401 || code == 403 || code == 405) {
            return code;
        }
        if (code == 404 || code == 3003 || code == 3012 || code == 3013
                || code == 4004 || code == 4005 || code == 6004) {
            return 404;
        }
        if (code == 500 || code == 4010 || code == 5001 || (code >= 3101 && code <= 3103)) {
            return 500;
        }
        return 400;
    }
}
