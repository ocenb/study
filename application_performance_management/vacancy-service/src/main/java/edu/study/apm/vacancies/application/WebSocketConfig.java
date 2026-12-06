package edu.study.apm.vacancies.application;

import edu.study.apm.vacancies.adapter.in.ws.ParseWebSocketHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private final ParseWebSocketHandler parseWebSocketHandler;

    public WebSocketConfig(ParseWebSocketHandler parseWebSocketHandler) {
        this.parseWebSocketHandler = parseWebSocketHandler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(parseWebSocketHandler, "/ws/parse").setAllowedOrigins("*");
    }
}
