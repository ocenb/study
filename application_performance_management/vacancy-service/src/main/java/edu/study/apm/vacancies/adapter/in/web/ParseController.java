package edu.study.apm.vacancies.adapter.in.web;

import edu.study.apm.vacancies.application.ParseJobService;
import edu.study.apm.vacancies.domain.model.ParseJob;
import edu.study.apm.vacancies.domain.model.ParseJobStatus;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/parse")
public class ParseController {
    private final ParseJobService parseJobService;

    public ParseController(ParseJobService parseJobService) {
        this.parseJobService = parseJobService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ParseJob startParse(@RequestBody StartParseRequest request) {
        if (request == null || request.url() == null || request.url().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите поле url");
        }
        long delayMs = request.delayMs() == null ? 0L : request.delayMs();
        try {
            return parseJobService.submit(request.url(), delayMs, null);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
    }

    @GetMapping("/{id}/status")
    public ParseJob getStatus(@PathVariable UUID id) {
        return parseJobService.findJob(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Задача парсинга не найдена"));
    }

    @GetMapping("/{id}/result")
    public ResponseEntity<ParseJobService.ParseJobResult> getResult(@PathVariable UUID id) {
        ParseJobService.ParseJobResult result = parseJobService.findResult(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Задача парсинга не найдена"));
        if (result.job().status() == ParseJobStatus.QUEUED || result.job().status() == ParseJobStatus.RUNNING) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(result);
        }
        return ResponseEntity.ok(result);
    }

    public record StartParseRequest(String url, Long delayMs) {}
}
