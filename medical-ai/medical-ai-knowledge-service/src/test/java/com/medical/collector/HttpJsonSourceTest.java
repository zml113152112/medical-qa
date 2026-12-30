package com.medical.collector;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medical.config.MedicalCollectorProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** HttpJsonSource 单测：JSON 字段映射、嵌套 items-path、非 200 与缺失数组的失败处理。 */
class HttpJsonSourceTest {

    private HttpServer server;
    private final AtomicReference<String> responseBody = new AtomicReference<>("{}");
    private final AtomicInteger responseStatus = new AtomicInteger(200);
    private final AtomicInteger hits = new AtomicInteger(0);
    private final HttpJsonSource source = httpJsonSource();
    private final MedicalCollectorProperties props = new MedicalCollectorProperties();

    private static HttpJsonSource httpJsonSource() {
        HttpJsonSource source = new HttpJsonSource();
        source.objectMapper = new ObjectMapper();
        return source;
    }

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/feed", exchange -> {
            hits.incrementAndGet();
            byte[] body = responseBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(responseStatus.get(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private MedicalCollectorProperties.SourceConfig config() {
        MedicalCollectorProperties.SourceConfig c = new MedicalCollectorProperties.SourceConfig();
        c.setName("external-json");
        c.setType("http");
        c.setUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/feed");
        c.setItemsPath("data.items");
        c.setIdField("id");
        c.setTitleField("name");
        c.setContentField("body");
        c.setCategoryField("categoryCode");
        c.setSourceField("src");
        c.setPublisherField("pub");
        c.setSourceUrlField("link");
        c.setPublishDateField("date");
        c.setTagsField("tags");
        c.setCategoryCode("ARTICLE");
        return c;
    }

    @Test
    void mapsJsonItemsWithConfiguredFields() throws Exception {
        responseBody.set("{\"code\":0,\"data\":{\"items\":["
                + "{\"id\":\"a-1\",\"name\":\"痛风饮食注意什么\",\"body\":\"一、低嘌呤饮食\\n限制动物内脏与浓肉汤。\","
                + "\"categoryCode\":\"DISEASE_ENDOCRINE\",\"src\":\"某健康科普平台\",\"pub\":\"某医院营养科\","
                + "\"link\":\"https://example.org/gout-diet\",\"date\":\"2025-05-20\",\"tags\":[\"痛风\",\"饮食\"]},"
                + "{\"id\":\"a-2\",\"name\":\"\",\"body\":\"缺标题应跳过\"},"
                + "{\"name\":\"无 id 条目\",\"body\":\"正文第二段\",\"tags\":\"限盐,运动\"}"
                + "]}}");

        List<CollectedItem> items = source.collect(config(), props);

        assertEquals(2, items.size());
        assertEquals(1, hits.get());
        CollectedItem first = items.get(0);
        assertEquals("external-json", first.sourceName());
        assertEquals("a-1", first.externalId());
        assertEquals("痛风饮食注意什么", first.title());
        assertTrue(first.content().contains("低嘌呤饮食"));
        assertEquals("DISEASE_ENDOCRINE", first.categoryCode());
        assertEquals("某健康科普平台", first.source());
        assertEquals("某医院营养科", first.publisher());
        assertEquals("https://example.org/gout-diet", first.sourceUrl());
        assertEquals(LocalDate.of(2025, 5, 20), first.publishDate());
        assertEquals(List.of("痛风", "饮食"), first.tags());

        // 无 id/分类/来源时使用行号与默认值
        CollectedItem second = items.get(1);
        assertEquals("row-3", second.externalId());
        assertEquals("ARTICLE", second.categoryCode());
        assertEquals("HTTP 采集源：external-json", second.source());
        assertEquals("collector://http/external-json/row-3", second.sourceUrl());
        assertEquals(List.of("限盐", "运动"), second.tags());
    }

    @Test
    void non200StatusFails() {
        responseStatus.set(503);
        responseBody.set("{\"error\":\"unavailable\"}");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> source.collect(config(), props));
        assertTrue(e.getMessage().contains("503"), e.getMessage());
    }

    @Test
    void missingItemsArrayFails() {
        responseBody.set("{\"code\":0,\"data\":{\"list\":[]}}");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> source.collect(config(), props));
        assertTrue(e.getMessage().contains("items-path=data.items"), e.getMessage());
    }

    @Test
    void missingUrlFails() {
        MedicalCollectorProperties.SourceConfig c = config();
        c.setUrl("");
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> source.collect(c, props));
        assertTrue(e.getMessage().contains("未配置 url"), e.getMessage());
        assertEquals(0, hits.get());
    }
}
