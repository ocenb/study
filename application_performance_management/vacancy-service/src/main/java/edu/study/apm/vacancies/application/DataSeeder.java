package edu.study.apm.vacancies.application;

import edu.study.apm.vacancies.adapter.out.persistence.VacancyJpaRepository;
import jakarta.annotation.PostConstruct;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class DataSeeder {
    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private static final String[] CITIES = {
            "Москва", "Санкт-Петербург", "Казань", "Екатеринбург", "Новосибирск", "Нижний Новгород"
    };
    private static final String[] COMPANIES = {
            "FinTech Lab", "CloudPay", "StreamCore", "DataGrid", "QualityHub", "ScaleNet", "CoreBank", "MeshOps"
    };
    private static final String[] TITLES = {
            "Senior Java Backend Developer",
            "Middle Java Developer",
            "Platform Performance Engineer",
            "Backend Engineer (Spring Boot)",
            "Distributed Systems Developer",
            "Java Tech Lead",
            "Highload API Engineer",
            "Java Microservices Developer"
    };
    private static final String[] SKILL_SETS = {
            "Java, Spring Boot, PostgreSQL, Redis, Kafka",
            "Java, Spring Boot, SQL, Docker, Git",
            "Java, JVM, Prometheus, Redis, Kubernetes",
            "Java, Spring Boot, Hibernate, PostgreSQL, Linux",
            "Java, Kafka, Redis, Kubernetes, PostgreSQL",
            "Java, WebSocket, Spring MVC, Caffeine, Micrometer"
    };

    private final VacancyJpaRepository repository;
    private final JdbcTemplate jdbcTemplate;
    private final int seedCount;

    public DataSeeder(
            VacancyJpaRepository repository,
            JdbcTemplate jdbcTemplate,
            @Value("${vacancy.seed.count:2500}") int seedCount
    ) {
        this.repository = repository;
        this.jdbcTemplate = jdbcTemplate;
        this.seedCount = seedCount;
    }

    @PostConstruct
    public void seedIfEmpty() {
        if (seedCount <= 0 || repository.count() > 0) {
            return;
        }
        List<Row> rows = new ArrayList<>(seedCount);
        LocalDate baseDate = LocalDate.of(2026, 11, 23);

        rows.add(new Row("1000150058", "https://career.habr.com/vacancies/1000150058",
                "Senior Java Backend Developer", "FinTech Lab", "от 260 000 до 340 000 ₽",
                "Java, Spring Boot, PostgreSQL, Redis, Kafka", "Москва", LocalDate.of(2026, 11, 18)));
        rows.add(new Row("1000150059", "https://career.habr.com/vacancies/1000150059",
                "Middle Java Developer", "CloudPay", "от 180 000 ₽",
                "Java, Spring Boot, SQL, Docker", "Санкт-Петербург", LocalDate.of(2026, 11, 19)));
        rows.add(new Row("1000150060", "https://career.habr.com/vacancies/1000150060",
                "Platform Performance Engineer", "StreamCore", "от 3 200 до 4 000 $",
                "Java, JVM, Prometheus, Redis, Kubernetes", "Москва", LocalDate.of(2026, 11, 20)));
        rows.add(new Row("1000150061", "https://career.habr.com/vacancies/1000150061",
                "Backend Engineer (Spring)", "DataGrid", "до 220 000 ₽",
                "Java, Spring Boot, Hibernate, PostgreSQL", "Казань", LocalDate.of(2026, 11, 21)));
        rows.add(new Row("1000150062", "https://career.habr.com/vacancies/1000150062",
                "Java QA Automation Engineer", "QualityHub", null,
                "Java, JUnit, HTTP, SQL", "Екатеринбург", LocalDate.of(2026, 11, 22)));
        rows.add(new Row("1000150063", "https://career.habr.com/vacancies/1000150063",
                "Distributed Systems Developer", "ScaleNet", "от 2 800 €",
                "Java, Kafka, Redis, Kubernetes, PostgreSQL", "Санкт-Петербург", LocalDate.of(2026, 11, 23)));

        for (int i = rows.size(); i < seedCount; i++) {
            String id = String.valueOf(2000000000L + i);
            String city = CITIES[i % CITIES.length];
            String company = COMPANIES[i % COMPANIES.length];
            String title = TITLES[i % TITLES.length] + " #" + (i + 1);
            String skills = SKILL_SETS[i % SKILL_SETS.length];
            String salary = buildSalary(i);
            LocalDate published = baseDate.minusDays(i % 90);
            rows.add(new Row(
                    id,
                    "https://career.habr.com/vacancies/" + id,
                    title,
                    company,
                    salary,
                    skills,
                    city,
                    published
            ));
        }

        jdbcTemplate.batchUpdate(
                "INSERT INTO vacancies (id, url, title, company, salary, requirements, city, published_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                new BatchPreparedStatementSetter() {
                    @Override
                    public void setValues(PreparedStatement ps, int i) throws SQLException {
                        Row r = rows.get(i);
                        ps.setString(1, r.id());
                        ps.setString(2, r.url());
                        ps.setString(3, r.title());
                        ps.setString(4, r.company());
                        ps.setString(5, r.salary());
                        ps.setString(6, r.requirements());
                        ps.setString(7, r.city());
                        ps.setDate(8, Date.valueOf(r.publishedAt()));
                    }

                    @Override
                    public int getBatchSize() {
                        return rows.size();
                    }
                }
        );
        log.info("Seeded {} vacancies into database before web server startup", rows.size());
    }

    private String buildSalary(int index) {
        if (index % 7 == 0) {
            return null;
        }
        int base = 140_000 + (index % 15) * 15_000;
        if (index % 5 == 0) {
            return "от " + base + " до " + (base + 60_000) + " ₽";
        }
        if (index % 11 == 0) {
            int usd = 2400 + (index % 10) * 250;
            return "от " + usd + " до " + (usd + 700) + " $";
        }
        return "от " + base + " ₽";
    }

    private record Row(
            String id,
            String url,
            String title,
            String company,
            String salary,
            String requirements,
            String city,
            LocalDate publishedAt
    ) {}
}
