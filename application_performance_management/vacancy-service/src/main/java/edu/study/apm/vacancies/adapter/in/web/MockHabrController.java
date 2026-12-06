package edu.study.apm.vacancies.adapter.in.web;

import edu.study.apm.vacancies.domain.model.Vacancy;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/mock-habr")
public class MockHabrController {
    private static final Map<String, MockVacancyFixture> FIXTURES = Map.of(
            "1000150058", new MockVacancyFixture(
                    "1000150058",
                    "Senior Java Backend Developer",
                    "FinTech Lab",
                    "от 260 000 до 340 000 ₽",
                    "Москва",
                    "2026-11-18",
                    List.of("Java", "Spring Boot", "PostgreSQL", "Redis", "Kafka"),
                    List.of("Опыт коммерческой разработки на Java 17/21 от 4 лет",
                            "Глубокое понимание Spring Boot, транзакций и кэширования",
                            "Опыт профилирования JVM и нагрузочного тестирования")
            ),
            "1000150059", new MockVacancyFixture(
                    "1000150059",
                    "Middle Java Developer",
                    "CloudPay",
                    "от 180 000 ₽",
                    "Санкт-Петербург",
                    "2026-11-19",
                    List.of("Java", "Spring Boot", "SQL", "Docker"),
                    List.of("Уверенное знание Java и Spring MVC",
                            "Опыт работы с реляционными БД и REST API")
            ),
            "1000150060", new MockVacancyFixture(
                    "1000150060",
                    "Platform Performance Engineer",
                    "StreamCore",
                    "от 3 200 до 4 000 $",
                    "Москва",
                    "2026-11-20",
                    List.of("Java", "JVM", "Prometheus", "Redis", "Kubernetes"),
                    List.of("Опыт анализа GC-логов и heap dump в Eclipse MAT",
                            "Понимание сетевых протоколов HTTP и WebSocket")
            ),
            "1000150061", new MockVacancyFixture(
                    "1000150061",
                    "Backend Engineer (Spring)",
                    "DataGrid",
                    "до 220 000 ₽",
                    "Казань",
                    "2026-11-21",
                    List.of("Java", "Spring Boot", "Hibernate", "PostgreSQL"),
                    List.of("Проектирование микросервисов и интеграционных тестов")
            )
    );

    @GetMapping(value = "/vacancies/{id}", produces = MediaType.TEXT_HTML_VALUE + ";charset=UTF-8")
    public String vacancyHtml(@PathVariable String id) {
        MockVacancyFixture fixture = FIXTURES.get(id);
        if (fixture == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Mock-вакансия не найдена: " + id);
        }
        StringBuilder chips = new StringBuilder();
        for (String chip : fixture.chips()) {
            chips.append("<div class=\"basic-chip\">").append(chip).append("</div>");
        }
        StringBuilder bullets = new StringBuilder();
        for (String item : fixture.requirements()) {
            bullets.append("<li>").append(item).append("</li>");
        }
        return """
                <!doctype html>
                <html lang="ru">
                <head>
                  <meta charset="UTF-8">
                  <title>%s — Хабр Карьера (mock)</title>
                  <script type="application/ld+json">
                    {
                      "@context": "https://schema.org",
                      "@type": "JobPosting",
                      "title": "%s",
                      "datePosted": "%s",
                      "hiringOrganization": { "name": "%s" },
                      "jobLocation": { "address": { "addressLocality": "%s" } }
                    }
                  </script>
                </head>
                <body>
                  <div class="vacancy-header__salary">
                    <div class="basic-salary">%s</div>
                  </div>
                  <section class="content-section">
                    <h2>Требования</h2>
                    <div class="vacancy-meta">%s</div>
                  </section>
                  <div class="vacancy-description__text">
                    <h3>Основные требования</h3>
                    <ul>%s</ul>
                  </div>
                </body>
                </html>
                """.formatted(
                fixture.title(),
                fixture.title(),
                fixture.publishedAt(),
                fixture.company(),
                fixture.city(),
                fixture.salary(),
                chips,
                bullets
        );
    }

    @GetMapping(value = "/api/vacancies", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Vacancy> restVacancies() {
        return List.of(
                new Vacancy("1000150058", "https://career.habr.com/vacancies/1000150058",
                        "Senior Java Backend Developer", "FinTech Lab", "от 260 000 до 340 000 ₽",
                        "Java, Spring Boot, PostgreSQL, Redis, Kafka", "Москва", LocalDate.of(2026, 11, 18)),
                new Vacancy("1000150059", "https://career.habr.com/vacancies/1000150059",
                        "Middle Java Developer", "CloudPay", "от 180 000 ₽",
                        "Java, Spring Boot, SQL, Docker", "Санкт-Петербург", LocalDate.of(2026, 11, 19)),
                new Vacancy("1000150060", "https://career.habr.com/vacancies/1000150060",
                        "Platform Performance Engineer", "StreamCore", "от 3 200 до 4 000 $",
                        "Java, JVM, Prometheus, Redis, Kubernetes", "Москва", LocalDate.of(2026, 11, 20)),
                new Vacancy("1000150061", "https://career.habr.com/vacancies/1000150061",
                        "Backend Engineer (Spring)", "DataGrid", "до 220 000 ₽",
                        "Java, Spring Boot, Hibernate, PostgreSQL", "Казань", LocalDate.of(2026, 11, 21))
        );
    }

    private record MockVacancyFixture(
            String id,
            String title,
            String company,
            String salary,
            String city,
            String publishedAt,
            List<String> chips,
            List<String> requirements
    ) {}
}
