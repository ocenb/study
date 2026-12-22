package edu.study.apm.storage;

import static org.assertj.core.api.Assertions.assertThat;

import edu.study.apm.storage.model.CompanyInfo;
import edu.study.apm.storage.model.SalaryInfo;
import edu.study.apm.storage.model.VacancyRecord;
import edu.study.apm.storage.mongo.VacancyDocument;
import edu.study.apm.storage.postgres.CompanyJpaRepository;
import edu.study.apm.storage.postgres.PostgresVacancyStorage;
import edu.study.apm.storage.postgres.VacancyJpaRepository;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.test.context.TestPropertySource;

@DataJpaTest
@Import({PostgresVacancyStorage.class, com.fasterxml.jackson.databind.ObjectMapper.class})
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:pg_compat_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
class StorageMappingTest {
    @Autowired PostgresVacancyStorage postgresStorage;
    @Autowired VacancyJpaRepository vacancyRepository;
    @Autowired CompanyJpaRepository companyRepository;
    @Autowired EntityManager entityManager;

    @Test
    void postgresStorageInsertsQueriesByCityAndSkillAndUpdatesCompanyAtomically() {
        VacancyRecord v1 = sampleVacancy("vac-1", "FinTech Lab", "Москва", List.of("Java", "Spring Boot", "Redis"), LocalDate.of(2026, 12, 20));
        VacancyRecord v2 = sampleVacancy("vac-2", "FinTech Lab", "Москва", List.of("Java", "PostgreSQL"), LocalDate.of(2026, 12, 10));
        VacancyRecord v3 = sampleVacancy("vac-3", "CloudPay", "Казань", List.of("Java", "Redis", "Kafka"), LocalDate.of(2026, 12, 21));

        postgresStorage.insertOne(v1);
        assertThat(postgresStorage.insertBatch(List.of(v2, v3))).isEqualTo(2);

        // Two distinct companies despite three vacancies
        assertThat(postgresStorage.stats().vacanciesCount()).isEqualTo(3);
        assertThat(postgresStorage.stats().companiesCount()).isEqualTo(2);

        // Read by key returns joined company + full skills + extras
        VacancyRecord loaded = postgresStorage.findById("vac-1").orElseThrow();
        assertThat(loaded.company().name()).isEqualTo("FinTech Lab");
        assertThat(loaded.skills()).containsExactlyInAnyOrder("Java", "Spring Boot", "Redis");
        assertThat(loaded.extraAttributes()).containsEntry("englishLevel", "B2");

        // Filter by city + week range
        List<VacancyRecord> moscowWeek = postgresStorage.findByCityAndDateRange(
                "Москва", LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 22));
        assertThat(moscowWeek).extracting(VacancyRecord::id).containsExactly("vac-1");

        // Filter by skill + week range preserves ALL skills on matched vacancies
        List<VacancyRecord> redisWeek = postgresStorage.findBySkillAndDateRange(
                "Redis", LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 22));
        assertThat(redisWeek).extracting(VacancyRecord::id).containsExactly("vac-3", "vac-1");
        assertThat(redisWeek.get(0).skills()).containsExactlyInAnyOrder("Java", "Redis", "Kafka");

        // Updating company updates 1 row in companies table and immediately reflects on both vacancies
        long modified = postgresStorage.updateCompanyIndustry("FinTech Lab", "Banking & Payments");
        entityManager.clear();
        assertThat(modified).isEqualTo(1L);
        assertThat(postgresStorage.findById("vac-1").orElseThrow().company().industry()).isEqualTo("Banking & Payments");
        assertThat(postgresStorage.findById("vac-2").orElseThrow().company().industry()).isEqualTo("Banking & Payments");
    }

    @Test
    void mongoDocumentRoundTripsNestedFieldsAndDeclaresExpectedIndexes() {
        VacancyRecord original = sampleVacancy("vac-99", "StreamCore", "Санкт-Петербург",
                List.of("Java", "MongoDB", "Kafka"), LocalDate.of(2026, 12, 22));
        VacancyDocument doc = VacancyDocument.fromRecord(original);
        assertThat(doc.toRecord()).isEqualTo(original);

        CompoundIndexes indexes = VacancyDocument.class.getAnnotation(CompoundIndexes.class);
        assertThat(indexes).isNotNull();
        assertThat(indexes.value()).hasSize(3);
    }

    private VacancyRecord sampleVacancy(String id, String company, String city, List<String> skills, LocalDate date) {
        return new VacancyRecord(
                id,
                "https://career.habr.com/vacancies/" + id,
                "Java Developer " + id,
                new CompanyInfo(company, "FinTech", "500-1000"),
                city,
                new SalaryInfo("от 250 000 ₽", 250_000L, 320_000L, "RUB"),
                skills,
                true,
                "Senior",
                date,
                Map.of("source", "career.habr.com", "englishLevel", "B2")
        );
    }
}
