package edu.study.apm.storage.model;

public record StorageStats(
        String engine,
        long vacanciesCount,
        long companiesCount
) {}
