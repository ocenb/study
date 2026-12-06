package edu.study.apm.vacancies.adapter.out.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.study.apm.vacancies.domain.model.VacancyAnalysis;
import edu.study.apm.vacancies.domain.port.out.AnalysisResultPort;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class JpaAnalysisResultAdapter implements AnalysisResultPort {
    private final AnalysisReportJpaRepository repository;
    private final ObjectMapper objectMapper;

    public JpaAnalysisResultAdapter(AnalysisReportJpaRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @Override
    public void publish(VacancyAnalysis analysis) {
        try {
            String json = objectMapper.writeValueAsString(analysis);
            AnalysisReportEntity entity = new AnalysisReportEntity(
                    UUID.randomUUID(),
                    analysis.generatedAt(),
                    analysis.source(),
                    analysis.totalVacancies(),
                    analysis.vacanciesWithSalary(),
                    analysis.minSalaryRub(),
                    analysis.maxSalaryRub(),
                    analysis.averageSalaryRub(),
                    analysis.medianSalaryRub(),
                    json
            );
            repository.save(entity);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Не удалось сериализовать отчёт анализа вакансий", exception);
        }
    }

    @Override
    public String publisherName() {
        return "jpa-database";
    }
}
