package edu.study.apm.storage.model;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record VacancyRecord(
        String id,
        String url,
        String title,
        CompanyInfo company,
        String city,
        SalaryInfo salary,
        List<String> skills,
        boolean remoteAllowed,
        String grade,
        LocalDate publishedAt,
        Map<String, String> extraAttributes
) {}
