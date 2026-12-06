package edu.study.apm.vacancies.domain.model;

import java.io.Serializable;
import java.time.LocalDate;

public record Vacancy(
        String id,
        String url,
        String title,
        String company,
        String salary,
        String requirements,
        String city,
        LocalDate publishedAt
) implements Serializable {}
