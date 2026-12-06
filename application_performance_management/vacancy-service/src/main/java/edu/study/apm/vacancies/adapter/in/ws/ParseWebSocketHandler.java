package edu.study.apm.vacancies.adapter.in.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.study.apm.vacancies.application.ParseJobService;
import edu.study.apm.vacancies.domain.model.ParseJob;
import edu.study.apm.vacancies.domain.model.ParseJobStatus;
import edu.study.apm.vacancies.domain.model.SalaryRange;
import edu.study.apm.vacancies.domain.model.Vacancy;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Component
public class ParseWebSocketHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(ParseWebSocketHandler.class);

    private final ParseJobService parseJobService;
    private final ObjectMapper objectMapper;
    private final Map<String, Object> sessionLocks = new ConcurrentHashMap<>();

    public ParseWebSocketHandler(ParseJobService parseJobService, ObjectMapper objectMapper) {
        this.parseJobService = parseJobService;
        this.objectMapper = objectMapper;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessionLocks.put(session.getId(), new Object());
        log.debug("WebSocket session {} connected", session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        try {
            WsParseRequest request = objectMapper.readValue(message.getPayload(), WsParseRequest.class);
            long delayMs = request.delayMs() == null ? 0L : request.delayMs();
            ParseJob job = parseJobService.submit(request.url(), delayMs, result -> pushResult(session, result));
            sendJson(session, new WsServerMessage(
                    "ACCEPTED",
                    job.id(),
                    job.status(),
                    job.delayMs(),
                    null,
                    null,
                    null,
                    null
            ));
        } catch (IllegalArgumentException exception) {
            sendJson(session, new WsServerMessage(
                    "ERROR",
                    null,
                    ParseJobStatus.FAILED,
                    0L,
                    null,
                    null,
                    null,
                    exception.getMessage()
            ));
        } catch (IOException exception) {
            sendJson(session, new WsServerMessage(
                    "ERROR",
                    null,
                    ParseJobStatus.FAILED,
                    0L,
                    null,
                    null,
                    null,
                    "Некорректный JSON-запрос WebSocket"
            ));
        }
    }

    private void pushResult(WebSocketSession session, ParseJobService.ParseJobResult result) {
        ParseJob job = result.job();
        String type = job.status() == ParseJobStatus.SUCCEEDED ? "RESULT" : "ERROR";
        sendJson(session, new WsServerMessage(
                type,
                job.id(),
                job.status(),
                job.delayMs(),
                job.durationMs(),
                result.vacancy(),
                result.salaryRange(),
                job.error()
        ));
    }

    private void sendJson(WebSocketSession session, WsServerMessage payload) {
        Object lock = sessionLocks.get(session.getId());
        if (lock == null || !session.isOpen()) {
            return;
        }
        synchronized (lock) {
            if (!session.isOpen()) {
                return;
            }
            try {
                session.sendMessage(new TextMessage(objectMapper.writeValueAsString(payload)));
            } catch (IOException exception) {
                log.warn("Failed to send WebSocket message to session {}: {}", session.getId(), exception.getMessage());
            }
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessionLocks.remove(session.getId());
        log.debug("WebSocket session {} closed ({})", session.getId(), status);
    }

    public record WsParseRequest(String url, Long delayMs) {}

    public record WsServerMessage(
            String type,
            UUID jobId,
            ParseJobStatus status,
            long delayMs,
            Long durationMs,
            Vacancy vacancy,
            SalaryRange salaryRange,
            String error
    ) {}
}
