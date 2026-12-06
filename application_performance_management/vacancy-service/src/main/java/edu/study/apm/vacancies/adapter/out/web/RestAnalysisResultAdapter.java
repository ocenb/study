package edu.study.apm.vacancies.adapter.out.web;

import edu.study.apm.vacancies.domain.model.VacancyAnalysis;
import edu.study.apm.vacancies.domain.port.out.AnalysisResultPort;
import java.util.Optional;

public class RestAnalysisResultAdapter implements AnalysisResultPort {
    private VacancyAnalysis published;

    @Override
    public void publish(VacancyAnalysis analysis) {
        this.published = analysis;
    }

    @Override
    public String publisherName() {
        return "rest-response";
    }

    public Optional<VacancyAnalysis> lastPublished() {
        return Optional.ofNullable(published);
    }
}
