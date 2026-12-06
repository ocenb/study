package edu.study.apm.vacancies.adapter.in.source;

import edu.study.apm.vacancies.adapter.out.persistence.VacancyEntity;
import edu.study.apm.vacancies.adapter.out.persistence.VacancyJpaRepository;
import edu.study.apm.vacancies.domain.model.Vacancy;
import edu.study.apm.vacancies.domain.port.out.VacancySourcePort;
import java.util.List;
import org.springframework.stereotype.Component;

@Component("jpaVacancySourceAdapter")
public class JpaVacancySourceAdapter implements VacancySourcePort {
    private final VacancyJpaRepository repository;

    public JpaVacancySourceAdapter(VacancyJpaRepository repository) {
        this.repository = repository;
    }

    @Override
    public List<Vacancy> loadVacancies() {
        return repository.findAll().stream().map(VacancyEntity::toDomain).toList();
    }

    @Override
    public String sourceName() {
        return "jpa-database";
    }
}
