package edu.study.apm.vacancies.domain.model;

import java.io.Serializable;

public record SalaryRange(
        Long minRub,
        Long maxRub,
        Currency originalCurrency
) implements Serializable {
    public long midpointRub() {
        if (minRub != null && maxRub != null) {
            return (minRub + maxRub) / 2;
        }
        if (minRub != null) {
            return minRub;
        }
        if (maxRub != null) {
            return maxRub;
        }
        throw new IllegalStateException("SalaryRange must contain at least one bound");
    }
}
