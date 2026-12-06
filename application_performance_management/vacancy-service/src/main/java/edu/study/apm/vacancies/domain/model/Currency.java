package edu.study.apm.vacancies.domain.model;

public enum Currency {
    RUB(1.0),
    USD(95.0),
    EUR(102.0);

    private final double rateToRub;

    Currency(double rateToRub) {
        this.rateToRub = rateToRub;
    }

    public double rateToRub() {
        return rateToRub;
    }

    public long toRub(long amount) {
        return Math.round(amount * rateToRub);
    }
}
