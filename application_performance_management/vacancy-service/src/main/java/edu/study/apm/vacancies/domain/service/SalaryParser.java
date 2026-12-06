package edu.study.apm.vacancies.domain.service;

import edu.study.apm.vacancies.domain.model.Currency;
import edu.study.apm.vacancies.domain.model.SalaryRange;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SalaryParser {
    private static final Pattern NUMBER_PATTERN = Pattern.compile("\\d[\\d\\s\\u00A0\\u202F]*");

    public Optional<SalaryRange> parse(String rawSalary) {
        if (rawSalary == null || rawSalary.isBlank()) {
            return Optional.empty();
        }
        String normalized = rawSalary.toLowerCase(Locale.ROOT).replace('ё', 'е').trim();
        Currency currency = detectCurrency(normalized);

        List<Long> numbers = new ArrayList<>();
        Matcher matcher = NUMBER_PATTERN.matcher(normalized);
        while (matcher.find()) {
            String digits = matcher.group().replaceAll("[\\s\\u00A0\\u202F]+", "");
            if (!digits.isEmpty()) {
                try {
                    long value = Long.parseLong(digits);
                    if (value > 0) {
                        numbers.add(value);
                    }
                } catch (NumberFormatException ignored) {
                    // Skip values that exceed signed 64-bit integer limits.
                }
            }
        }
        if (numbers.isEmpty()) {
            return Optional.empty();
        }

        Long minRub;
        Long maxRub;
        if (numbers.size() >= 2) {
            long first = currency.toRub(numbers.get(0));
            long second = currency.toRub(numbers.get(1));
            minRub = Math.min(first, second);
            maxRub = Math.max(first, second);
        } else {
            long amount = currency.toRub(numbers.get(0));
            boolean upperOnly = normalized.contains("до ") && !normalized.contains("от ");
            if (upperOnly) {
                minRub = null;
                maxRub = amount;
            } else {
                minRub = amount;
                maxRub = null;
            }
        }
        return Optional.of(new SalaryRange(minRub, maxRub, currency));
    }

    private Currency detectCurrency(String normalized) {
        if (normalized.contains("$") || normalized.contains("usd")) {
            return Currency.USD;
        }
        if (normalized.contains("€") || normalized.contains("eur")) {
            return Currency.EUR;
        }
        return Currency.RUB;
    }
}
