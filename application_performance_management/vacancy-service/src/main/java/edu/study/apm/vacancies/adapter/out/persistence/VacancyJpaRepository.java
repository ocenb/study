package edu.study.apm.vacancies.adapter.out.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VacancyJpaRepository extends JpaRepository<VacancyEntity, String> {
    List<VacancyEntity> findByCityIgnoreCaseOrderByPublishedAtDescIdAsc(String city);
}
