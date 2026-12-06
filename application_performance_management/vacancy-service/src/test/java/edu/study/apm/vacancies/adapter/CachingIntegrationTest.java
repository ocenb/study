package edu.study.apm.vacancies.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import edu.study.apm.vacancies.application.VacancyCatalogService;
import edu.study.apm.vacancies.domain.model.Vacancy;
import edu.study.apm.vacancies.domain.model.VacancyAnalysis;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cache-test;DB_CLOSE_DELAY=-1",
        "spring.cache.type=caffeine",
        "vacancy.seed.count=20"
})
class CachingIntegrationTest {
    @Autowired VacancyCatalogService catalogService;

    @Test
    void cachesHotReadsAndEvictsOnUpdate() {
        catalogService.evictAllCaches();
        catalogService.resetReadStats();

        // 1) First call -> cache miss (queries DB)
        Vacancy first = catalogService.findById("1000150058");
        assertThat(first.salary()).isEqualTo("от 260 000 до 340 000 ₽");
        assertThat(catalogService.readStats().vacancyByIdQueries()).isEqualTo(1);

        // 2) Repeat call -> cache hit (no DB query)
        Vacancy cached = catalogService.findById("1000150058");
        assertThat(cached).isEqualTo(first);
        assertThat(catalogService.readStats().vacancyByIdQueries()).isEqualTo(1);

        // 3) Analytics cache miss -> then hit
        VacancyAnalysis analytics1 = catalogService.getAnalyticsSummary();
        VacancyAnalysis analytics2 = catalogService.getAnalyticsSummary();
        assertThat(analytics2).isEqualTo(analytics1);
        assertThat(catalogService.readStats().analyticsQueries()).isEqualTo(1);

        // 4) Update triggers @CacheEvict across vacancyById, vacancyAnalytics, vacanciesByCity
        catalogService.updateVacancy(
                "1000150058",
                new VacancyCatalogService.UpdateVacancyRequest(null, null, "от 400 000 ₽", null, null)
        );

        // 5) Subsequent reads miss cache, query DB, and return fresh values
        Vacancy refreshed = catalogService.findById("1000150058");
        assertThat(refreshed.salary()).isEqualTo("от 400 000 ₽");
        assertThat(catalogService.readStats().vacancyByIdQueries()).isEqualTo(2);

        VacancyAnalysis analyticsAfterUpdate = catalogService.getAnalyticsSummary();
        assertThat(catalogService.readStats().analyticsQueries()).isEqualTo(2);
        assertThat(analyticsAfterUpdate.averageSalaryRub()).isNotEqualTo(analytics1.averageSalaryRub());
    }
}
