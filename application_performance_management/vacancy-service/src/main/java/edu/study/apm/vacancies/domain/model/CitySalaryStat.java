package edu.study.apm.vacancies.domain.model;

import java.io.Serializable;

public record CitySalaryStat(
        String city,
        long vacancyCount,
        long withSalaryCount,
        Long averageSalaryRub
) implements Serializable {}
