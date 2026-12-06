package edu.study.apm.vacancies.domain.model;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;

public record VacancyAnalysis(
        Instant generatedAt,
        String source,
        long totalVacancies,
        long vacanciesWithSalary,
        Long minSalaryRub,
        Long maxSalaryRub,
        Long averageSalaryRub,
        Long medianSalaryRub,
        List<CitySalaryStat> byCity,
        List<SkillCount> topSkills
) implements Serializable {}
