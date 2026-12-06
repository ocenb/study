package edu.study.apm.vacancies.adapter.out.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnalysisReportJpaRepository extends JpaRepository<AnalysisReportEntity, UUID> {
    List<AnalysisReportEntity> findTop10ByOrderByGeneratedAtDesc();
}
