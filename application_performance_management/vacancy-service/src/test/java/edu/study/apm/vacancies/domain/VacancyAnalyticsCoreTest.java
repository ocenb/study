package edu.study.apm.vacancies.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import edu.study.apm.vacancies.domain.model.CitySalaryStat;
import edu.study.apm.vacancies.domain.model.SkillCount;
import edu.study.apm.vacancies.domain.model.Vacancy;
import edu.study.apm.vacancies.domain.model.VacancyAnalysis;
import edu.study.apm.vacancies.domain.port.out.AnalysisResultPort;
import edu.study.apm.vacancies.domain.port.out.VacancySourcePort;
import edu.study.apm.vacancies.domain.service.SalaryParser;
import edu.study.apm.vacancies.domain.service.VacancyAnalyticsCore;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class VacancyAnalyticsCoreTest {
    private static final Instant FIXED_TIME = Instant.parse("2026-12-06T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_TIME, ZoneOffset.UTC);

    @Test
    void computesSalaryMetricsAndPublishesViaMockAdaptersWithoutSpring() {
        VacancySourcePort sourceMock = mock(VacancySourcePort.class);
        AnalysisResultPort publisherMock = mock(AnalysisResultPort.class);

        when(sourceMock.sourceName()).thenReturn("mock-source");
        when(sourceMock.loadVacancies()).thenReturn(List.of(
                new Vacancy("1", "https://career.habr.com/vacancies/1", "Senior Java", "A",
                        "от 260 000 до 340 000 ₽", "Java, Spring Boot, Redis", "Москва", LocalDate.of(2026, 11, 20)),
                new Vacancy("2", "https://career.habr.com/vacancies/2", "Middle Java", "B",
                        "от 180 000 ₽", "Java, Spring Boot, SQL", "Санкт-Петербург", LocalDate.of(2026, 11, 21)),
                new Vacancy("3", "https://career.habr.com/vacancies/3", "Platform Eng", "C",
                        "от 3 000 $", "Java, Redis, Kafka", "Москва", LocalDate.of(2026, 11, 22)),
                new Vacancy("4", "https://career.habr.com/vacancies/4", "QA Java", "D",
                        null, "Java, JUnit", null, LocalDate.of(2026, 11, 23))
        ));

        VacancyAnalyticsCore core = new VacancyAnalyticsCore(sourceMock, publisherMock, new SalaryParser(), FIXED_CLOCK);
        VacancyAnalysis result = core.execute();

        // Salaries in RUB: 180_000, 285_000 (3000 * 95), 300_000 -> avg = 255_000, median = 285_000
        assertThat(result.generatedAt()).isEqualTo(FIXED_TIME);
        assertThat(result.source()).isEqualTo("mock-source");
        assertThat(result.totalVacancies()).isEqualTo(4);
        assertThat(result.vacanciesWithSalary()).isEqualTo(3);
        assertThat(result.minSalaryRub()).isEqualTo(180_000L);
        assertThat(result.maxSalaryRub()).isEqualTo(300_000L);
        assertThat(result.averageSalaryRub()).isEqualTo(255_000L);
        assertThat(result.medianSalaryRub()).isEqualTo(285_000L);

        assertThat(result.byCity()).containsExactly(
                new CitySalaryStat("Москва", 2, 2, 292_500L),
                new CitySalaryStat("Не указан", 1, 0, null),
                new CitySalaryStat("Санкт-Петербург", 1, 1, 180_000L)
        );
        assertThat(result.topSkills()).startsWith(
                new SkillCount("Java", 4),
                new SkillCount("Redis", 2),
                new SkillCount("Spring Boot", 2)
        );

        ArgumentCaptor<VacancyAnalysis> captor = ArgumentCaptor.forClass(VacancyAnalysis.class);
        verify(sourceMock).loadVacancies();
        verify(sourceMock).sourceName();
        verify(publisherMock).publish(captor.capture());
        assertThat(captor.getValue()).isEqualTo(result);
        verifyNoMoreInteractions(sourceMock, publisherMock);
    }

    @Test
    void swapsAdaptersFreelyWithoutTouchingCoreLogic() {
        List<VacancyAnalysis> captured = new ArrayList<>();
        VacancySourcePort inMemorySource = new VacancySourcePort() {
            @Override
            public List<Vacancy> loadVacancies() {
                return List.of(
                        new Vacancy("10", "https://career.habr.com/vacancies/10", "Backend", "X",
                                "до 200 000 ₽", "Java, Docker", "Казань", LocalDate.of(2026, 11, 20)),
                        new Vacancy("11", "https://career.habr.com/vacancies/11", "Backend", "Y",
                                "от 240 000 ₽", "Java, Docker", "Казань", LocalDate.of(2026, 11, 21))
                );
            }

            @Override
            public String sourceName() {
                return "in-memory-stub";
            }
        };
        AnalysisResultPort collectingPublisher = new AnalysisResultPort() {
            @Override
            public void publish(VacancyAnalysis analysis) {
                captured.add(analysis);
            }

            @Override
            public String publisherName() {
                return "list-collector";
            }
        };

        VacancyAnalyticsCore core = new VacancyAnalyticsCore(inMemorySource, collectingPublisher, new SalaryParser(), FIXED_CLOCK);
        VacancyAnalysis analysis = core.execute();

        assertThat(captured).containsExactly(analysis);
        assertThat(analysis.averageSalaryRub()).isEqualTo(220_000L);
        assertThat(analysis.medianSalaryRub()).isEqualTo(220_000L);
    }

    @Test
    void handlesEmptySourceGracefully() {
        VacancySourcePort emptySource = mock(VacancySourcePort.class);
        AnalysisResultPort publisher = mock(AnalysisResultPort.class);
        when(emptySource.sourceName()).thenReturn("empty");
        when(emptySource.loadVacancies()).thenReturn(List.of());

        VacancyAnalyticsCore core = new VacancyAnalyticsCore(emptySource, publisher, new SalaryParser(), FIXED_CLOCK);
        VacancyAnalysis analysis = core.execute();

        assertThat(analysis.totalVacancies()).isZero();
        assertThat(analysis.vacanciesWithSalary()).isZero();
        assertThat(analysis.averageSalaryRub()).isNull();
        assertThat(analysis.medianSalaryRub()).isNull();
        verify(publisher).publish(analysis);
    }
}
