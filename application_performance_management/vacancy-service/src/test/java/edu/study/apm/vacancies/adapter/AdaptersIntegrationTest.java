package edu.study.apm.vacancies.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edu.study.apm.vacancies.adapter.in.source.FileVacancySourceAdapter;
import edu.study.apm.vacancies.adapter.in.source.RestApiVacancySourceAdapter;
import edu.study.apm.vacancies.adapter.out.persistence.AnalysisReportJpaRepository;
import edu.study.apm.vacancies.adapter.out.persistence.JpaAnalysisResultAdapter;
import edu.study.apm.vacancies.adapter.out.web.RestAnalysisResultAdapter;
import edu.study.apm.vacancies.domain.model.VacancyAnalysis;
import edu.study.apm.vacancies.domain.service.VacancyAnalyticsCore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.client.RestTemplate;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:adapters-test;DB_CLOSE_DELAY=-1",
        "vacancy.seed.count=12",
        "vacancy.hexagonal.rest-url=http://upstream.local/api/vacancies"
})
@AutoConfigureMockMvc
class AdaptersIntegrationTest {
    @Autowired FileVacancySourceAdapter fileSource;
    @Autowired RestApiVacancySourceAdapter restSource;
    @Autowired JpaAnalysisResultAdapter jpaPublisher;
    @Autowired AnalysisReportJpaRepository reportRepository;
    @Autowired RestTemplate restTemplate;
    @Autowired MockMvc mockMvc;

    @Test
    void fileAndRestAdaptersFeedTheSameDomainCoreAndPublishToDbOrRest() {
        long reportsBefore = reportRepository.count();

        // 1) File input adapter + JPA output adapter
        VacancyAnalysis fromFile = new VacancyAnalyticsCore(fileSource, jpaPublisher).execute();
        assertThat(fromFile.totalVacancies()).isEqualTo(6);
        assertThat(fromFile.vacanciesWithSalary()).isEqualTo(5);
        assertThat(reportRepository.count()).isEqualTo(reportsBefore + 1);

        // 2) REST API input adapter (via RestTemplate) + REST response output adapter
        MockRestServiceServer upstream = MockRestServiceServer.bindTo(restTemplate).build();
        upstream.expect(requestTo("http://upstream.local/api/vacancies"))
                .andRespond(withSuccess("""
                        [
                          {
                            "id": "501",
                            "url": "https://career.habr.com/vacancies/501",
                            "title": "Java Engineer",
                            "company": "UpstreamCo",
                            "salary": "от 200 000 ₽",
                            "requirements": "Java, Spring Boot",
                            "city": "Москва",
                            "publishedAt": "2026-11-20"
                          },
                          {
                            "id": "502",
                            "url": "https://career.habr.com/vacancies/502",
                            "title": "Senior Java",
                            "company": "UpstreamCo",
                            "salary": "от 300 000 ₽",
                            "requirements": "Java, Redis",
                            "city": "Москва",
                            "publishedAt": "2026-11-21"
                          }
                        ]
                        """, MediaType.APPLICATION_JSON));

        RestAnalysisResultAdapter restPublisher = new RestAnalysisResultAdapter();
        VacancyAnalysis fromRest = new VacancyAnalyticsCore(restSource, restPublisher).execute();
        upstream.verify();

        assertThat(fromRest.totalVacancies()).isEqualTo(2);
        assertThat(fromRest.averageSalaryRub()).isEqualTo(250_000L);
        assertThat(restPublisher.lastPublished()).contains(fromRest);
        // Output via REST adapter does not write to database
        assertThat(reportRepository.count()).isEqualTo(reportsBefore + 1);
    }

    @Test
    void controllerSelectsAdaptersDynamically() throws Exception {
        mockMvc.perform(post("/api/hexagonal/analyze").param("source", "file").param("output", "rest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sourceAdapter").value("file:vacancies-sample.json"))
                .andExpect(jsonPath("$.outputAdapter").value("rest-response"))
                .andExpect(jsonPath("$.analysis.totalVacancies").value(6));
    }
}
