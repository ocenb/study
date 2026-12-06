package edu.study.apm.vacancies.domain.model;

import java.time.Instant;
import java.util.UUID;

public record ParseJob(
        UUID id,
        String vacancyId,
        String url,
        ParseJobStatus status,
        long delayMs,
        Long durationMs,
        String error,
        Instant createdAt,
        Instant completedAt
) {}
