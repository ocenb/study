package edu.study.apm.vacancies.application;

import edu.study.apm.vacancies.adapter.out.http.HabrVacancyParser;
import edu.study.apm.vacancies.domain.model.ParseJob;
import edu.study.apm.vacancies.domain.model.ParseJobStatus;
import edu.study.apm.vacancies.domain.model.SalaryRange;
import edu.study.apm.vacancies.domain.model.Vacancy;
import edu.study.apm.vacancies.domain.model.VacancyLink;
import edu.study.apm.vacancies.domain.service.SalaryParser;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class ParseJobService {
    private static final Logger log = LoggerFactory.getLogger(ParseJobService.class);
    private static final long MAX_DELAY_MS = 15_000L;

    private final HabrVacancyParser parser;
    private final VacancyCatalogService catalogService;
    private final SalaryParser salaryParser = new SalaryParser();
    private final ConcurrentHashMap<UUID, ParseJobResult> jobs = new ConcurrentHashMap<>();
    private final ThreadPoolExecutor executor;

    public ParseJobService(HabrVacancyParser parser, VacancyCatalogService catalogService) {
        this.parser = parser;
        this.catalogService = catalogService;
        AtomicInteger threadId = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(
                4,
                8,
                30,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(64),
                runnable -> new Thread(runnable, "vacancy-parse-" + threadId.incrementAndGet())
        );
    }

    public ParseJob submit(String rawUrl, long requestedDelayMs, Consumer<ParseJobResult> onComplete) {
        VacancyLink link = VacancyLink.parse(rawUrl);
        long delayMs = Math.max(0L, Math.min(requestedDelayMs, MAX_DELAY_MS));
        UUID id = UUID.randomUUID();
        Instant createdAt = Instant.now();
        ParseJob queued = new ParseJob(id, link.id(), link.url(), ParseJobStatus.QUEUED, delayMs, null, null, createdAt, null);
        jobs.put(id, new ParseJobResult(queued, null, null));

        executor.execute(() -> runJob(id, link, delayMs, createdAt, onComplete));
        return queued;
    }

    public Optional<ParseJob> findJob(UUID id) {
        ParseJobResult state = jobs.get(id);
        return state == null ? Optional.empty() : Optional.of(state.job());
    }

    public Optional<ParseJobResult> findResult(UUID id) {
        return Optional.ofNullable(jobs.get(id));
    }

    private void runJob(UUID id, VacancyLink link, long delayMs, Instant createdAt, Consumer<ParseJobResult> onComplete) {
        long startedNanos = System.nanoTime();
        ParseJob running = new ParseJob(id, link.id(), link.url(), ParseJobStatus.RUNNING, delayMs, null, null, createdAt, null);
        jobs.put(id, new ParseJobResult(running, null, null));

        ParseJobResult finalResult;
        try {
            if (delayMs > 0) {
                Thread.sleep(delayMs);
            }
            Vacancy vacancy = parser.fetch(link);
            Vacancy saved = catalogService.saveOrUpdate(vacancy);
            SalaryRange salaryRange = salaryParser.parse(saved.salary()).orElse(null);
            long durationMs = Math.max(1L, (System.nanoTime() - startedNanos) / 1_000_000L);
            ParseJob succeeded = new ParseJob(
                    id, link.id(), link.url(), ParseJobStatus.SUCCEEDED, delayMs, durationMs, null, createdAt, Instant.now()
            );
            finalResult = new ParseJobResult(succeeded, saved, salaryRange);
            log.info("Parse job {} for vacancy {} succeeded in {} ms (delay={} ms)", id, link.id(), durationMs, delayMs);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            long durationMs = (System.nanoTime() - startedNanos) / 1_000_000L;
            ParseJob failed = new ParseJob(
                    id, link.id(), link.url(), ParseJobStatus.FAILED, delayMs, durationMs, "Выполнение прервано", createdAt, Instant.now()
            );
            finalResult = new ParseJobResult(failed, null, null);
        } catch (HabrVacancyParser.SourceException exception) {
            long durationMs = (System.nanoTime() - startedNanos) / 1_000_000L;
            ParseJob failed = new ParseJob(
                    id, link.id(), link.url(), ParseJobStatus.FAILED, delayMs, durationMs, exception.getMessage(), createdAt, Instant.now()
            );
            finalResult = new ParseJobResult(failed, null, null);
            log.warn("Parse job {} failed: {}", id, exception.getMessage());
        } catch (RuntimeException exception) {
            long durationMs = (System.nanoTime() - startedNanos) / 1_000_000L;
            ParseJob failed = new ParseJob(
                    id, link.id(), link.url(), ParseJobStatus.FAILED, delayMs, durationMs,
                    "Внутренняя ошибка парсинга: " + exception.getMessage(), createdAt, Instant.now()
            );
            finalResult = new ParseJobResult(failed, null, null);
            log.error("Parse job {} crashed", id, exception);
        }

        jobs.put(id, finalResult);
        if (onComplete != null) {
            onComplete.accept(finalResult);
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public record ParseJobResult(
            ParseJob job,
            Vacancy vacancy,
            SalaryRange salaryRange
    ) {}
}
