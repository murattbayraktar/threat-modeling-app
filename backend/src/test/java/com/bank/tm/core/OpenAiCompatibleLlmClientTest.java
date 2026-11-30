package com.bank.tm.core;

import com.bank.tm.core.llm.LlmRequest;
import com.bank.tm.core.llm.LlmTask;
import com.bank.tm.core.llm.OpenAiCompatibleLlmClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OpenAiCompatibleLlmClientTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void includesImageAsOpenAiCompatibleContentPart() throws Exception {
        JsonNode request = sendRequest(List.of("data:image/jpeg;base64,aGVsbG8="));
        JsonNode content = request.path("messages").path(1).path("content");

        assertTrue(content.isArray());
        assertEquals("text", content.path(0).path("type").asText());
        assertEquals("image_url", content.path(1).path("type").asText());
        assertEquals("data:image/jpeg;base64,aGVsbG8=",
                content.path(1).path("image_url").path("url").asText());
    }

    @Test
    void leavesTextOnlyMessageFormatUnchanged() throws Exception {
        JsonNode request = sendRequest(List.of());
        assertTrue(request.path("messages").path(1).path("content").isTextual());
    }

    private JsonNode sendRequest(List<String> images) throws Exception {
        AtomicReference<JsonNode> captured = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            captured.set(JSON.readTree(exchange.getRequestBody()));
            byte[] response = "{\"choices\":[{\"message\":{\"content\":\"{}\"}}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(baseUrl, "", "test-model",
                    Duration.ofSeconds(5), OpenAiCompatibleLlmClient.StructuredOutputMode.NONE);
            LlmRequest request = new LlmRequest(LlmTask.MODEL_EXTRACTION, "test", "system", "prompt",
                    "test", JSON.createObjectNode(), 0, null, JSON.createObjectNode(), images);
            client.complete(request);
            return captured.get();
        } finally {
            server.stop(0);
        }
    }
}
