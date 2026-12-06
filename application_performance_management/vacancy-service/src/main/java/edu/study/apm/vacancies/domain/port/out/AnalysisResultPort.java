package edu.study.apm.vacancies.domain.port.out;

import edu.study.apm.vacancies.domain.model.VacancyAnalysis;

public interface AnalysisResultPort {
    void publish(VacancyAnalysis analysis);

    String publisherName();
}
