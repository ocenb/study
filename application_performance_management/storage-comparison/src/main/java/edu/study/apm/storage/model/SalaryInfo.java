package edu.study.apm.storage.model;

public record SalaryInfo(
        String raw,
        Long minRub,
        Long maxRub,
        String currency
) {}
