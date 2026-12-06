package edu.study.apm.vacancies.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:delivery-test;DB_CLOSE_DELAY=-1",
                "vacancy.seed.count=6"
        }
)
class ParseDeliveryTest {
    @LocalServerPort int port;
    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;

    @Test
    void servesIndexHtmlAndCompletesRestPollingFlow() throws Exception {
        ResponseEntity<String> index = http.getForEntity("/", String.class);
        assertThat(index.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(index.getBody()).contains("REST + Polling").contains("WebSocket");

        String mockUrl = "http://127.0.0.1:" + port + "/mock-habr/vacancies/1000150058";
        ResponseEntity<JsonNode> started = http.postForEntity(
                "/api/parse",
                java.util.Map.of("url", mockUrl, "delayMs", 150),
                JsonNode.class
        );
        assertThat(started.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        String jobId = started.getBody().path("id").asText();

        String status = started.getBody().path("status").asText();
        int polls = 0;
        while (("QUEUED".equals(status) || "RUNNING".equals(status)) && polls < 30) {
            Thread.sleep(60);
            polls++;
            JsonNode statusBody = http.getForObject("/api/parse/{id}/status", JsonNode.class, jobId);
            status = statusBody.path("status").asText();
        }
        assertThat(status).isEqualTo("SUCCEEDED");

        ResponseEntity<JsonNode> result = http.getForEntity("/api/parse/{id}/result", JsonNode.class, jobId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody().path("vacancy").path("title").asText()).isEqualTo("Senior Java Backend Developer");
        assertThat(result.getBody().path("salaryRange").path("minRub").asLong()).isEqualTo(260_000L);
    }

    @Test
    void pushesResultImmediatelyOverWebSocket() throws Exception {
        String mockUrl = "http://127.0.0.1:" + port + "/mock-habr/vacancies/1000150059";
        List<JsonNode> received = new ArrayList<>();
        CompletableFuture<JsonNode> resultFuture = new CompletableFuture<>();
        StringBuilder frameBuffer = new StringBuilder();

        WebSocket ws = HttpClient.newHttpClient().newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(URI.create("ws://127.0.0.1:" + port + "/ws/parse"), new WebSocket.Listener() {
                    @Override
                    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        frameBuffer.append(data);
                        if (last) {
                            try {
                                JsonNode msg = json.readTree(frameBuffer.toString());
                                frameBuffer.setLength(0);
                                received.add(msg);
                                String type = msg.path("type").asText();
                                if ("RESULT".equals(type) || "ERROR".equals(type)) {
                                    resultFuture.complete(msg);
                                }
                            } catch (Exception e) {
                                resultFuture.completeExceptionally(e);
                            }
                        }
                        webSocket.request(1);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);

        ws.sendText(json.writeValueAsString(java.util.Map.of("url", mockUrl, "delayMs", 150)), true).get(5, TimeUnit.SECONDS);

        JsonNode finalMsg = resultFuture.get(5, TimeUnit.SECONDS);
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(2, TimeUnit.SECONDS);

        assertThat(received).hasSize(2);
        assertThat(received.get(0).path("type").asText()).isEqualTo("ACCEPTED");
        assertThat(finalMsg.path("type").asText()).isEqualTo("RESULT");
        assertThat(finalMsg.path("vacancy").path("title").asText()).isEqualTo("Middle Java Developer");
        assertThat(finalMsg.path("durationMs").asLong()).isGreaterThanOrEqualTo(140L);
    }
}
