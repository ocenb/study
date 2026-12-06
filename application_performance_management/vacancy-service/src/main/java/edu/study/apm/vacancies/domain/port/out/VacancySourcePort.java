package edu.study.apm.vacancies.domain.port.out;

import edu.study.apm.vacancies.domain.model.Vacancy;
import java.util.List;

public interface VacancySourcePort {
    List<Vacancy> loadVacancies();

    String sourceName();
}
