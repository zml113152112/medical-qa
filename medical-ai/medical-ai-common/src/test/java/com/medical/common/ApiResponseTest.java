package com.medical.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 通用返回实体 ApiResponse：统一 Object data + httpCode/code/success/message/timestamp。 */
class ApiResponseTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void successResponseCarriesHttpCodeCodeDataAndSuccess() throws Exception {
        ApiResponse response = ApiResponse.ok(List.of("a", "b"));
        assertEquals(200, response.getHttpCode());
        assertEquals(200, response.getCode());
        assertTrue(response.isSuccess());
        assertEquals("success", response.getMessage());
        assertTrue(response.getTimestamp() > 0);

        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(response));
        assertEquals(200, json.path("httpCode").asInt());
        assertEquals(200, json.path("code").asInt());
        assertTrue(json.path("success").asBoolean());
        assertEquals("a", json.path("data").get(0).asText());
    }

    @Test
    void dataIsAlwaysArbitraryObject() {
        assertEquals("plain-string", ApiResponse.ok("plain-string").getData());
        assertNull(ApiResponse.ok().getData());
        assertEquals(123, ApiResponse.ok(123).getData());
    }

    @Test
    void businessCodeMapsToSemanticHttpCode() {
        assertEquals(200, ApiResponse.fail(ResultCode.SUCCESS).getHttpCode());
        assertEquals(400, ApiResponse.fail(ResultCode.PARAM_INVALID).getHttpCode());
        assertEquals(400, ApiResponse.fail(ResultCode.SAFETY_BLOCKED).getHttpCode());
        assertEquals(401, ApiResponse.fail(ResultCode.UNAUTHORIZED).getHttpCode());
        assertEquals(403, ApiResponse.fail(ResultCode.FORBIDDEN).getHttpCode());
        assertEquals(404, ApiResponse.fail(ResultCode.NOT_FOUND).getHttpCode());
        assertEquals(404, ApiResponse.fail(ResultCode.SESSION_NOT_FOUND).getHttpCode());
        assertEquals(404, ApiResponse.fail(ResultCode.DOCUMENT_NOT_FOUND).getHttpCode());
        assertEquals(405, ApiResponse.fail(ResultCode.METHOD_NOT_ALLOWED).getHttpCode());
        assertEquals(500, ApiResponse.fail(ResultCode.INTERNAL_ERROR).getHttpCode());
        assertEquals(500, ApiResponse.fail(ResultCode.PROVIDER_UNAVAILABLE).getHttpCode());
    }

    @Test
    void failureResponseKeepsBusinessCodeAndMessage() throws Exception {
        ApiResponse response = ApiResponse.fail(ResultCode.PARAM_INVALID, "username: 用户名不能为空");
        assertFalse(response.isSuccess());
        assertEquals(400, response.getHttpCode());
        assertEquals(1001, response.getCode());
        assertEquals("username: 用户名不能为空", response.getMessage());
        assertNull(response.getData());

        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(response));
        assertEquals(400, json.path("httpCode").asInt());
        assertEquals(1001, json.path("code").asInt());
        assertFalse(json.path("success").asBoolean());
        assertTrue(json.has("data"), "data 字段必须始终存在（失败时为 null）");
        assertTrue(json.path("data").isNull());
    }
}
