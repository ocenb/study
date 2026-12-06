package edu.study.apm.vacancies.domain;

import static org.assertj.core.api.Assertions.assertThat;

import edu.study.apm.vacancies.domain.model.Currency;
import edu.study.apm.vacancies.domain.model.SalaryRange;
import edu.study.apm.vacancies.domain.service.SalaryParser;
import org.junit.jupiter.api.Test;

class SalaryParserTest {
    private final SalaryParser parser = new SalaryParser();

    @Test
    void parsesRubRangeWithSpaces() {
        SalaryRange range = parser.parse("от 260 000 до 340 000 ₽").orElseThrow();

        assertThat(range.minRub()).isEqualTo(260_000L);
        assertThat(range.maxRub()).isEqualTo(340_000L);
        assertThat(range.midpointRub()).isEqualTo(300_000L);
        assertThat(range.originalCurrency()).isEqualTo(Currency.RUB);
    }

    @Test
    void parsesLowerBoundOnlyRub() {
        SalaryRange range = parser.parse("от 180\u00A0000 ₽").orElseThrow();

        assertThat(range.minRub()).isEqualTo(180_000L);
        assertThat(range.maxRub()).isNull();
        assertThat(range.midpointRub()).isEqualTo(180_000L);
    }

    @Test
    void parsesUpperBoundOnlyRub() {
        SalaryRange range = parser.parse("до 220 000 руб.").orElseThrow();

        assertThat(range.minRub()).isNull();
        assertThat(range.maxRub()).isEqualTo(220_000L);
        assertThat(range.midpointRub()).isEqualTo(220_000L);
    }

    @Test
    void convertsUsdAndEurToRub() {
        SalaryRange usd = parser.parse("от 3 200 до 4 000 $").orElseThrow();
        SalaryRange eur = parser.parse("от 2 800 €").orElseThrow();

        assertThat(usd.originalCurrency()).isEqualTo(Currency.USD);
        assertThat(usd.minRub()).isEqualTo(304_000L);
        assertThat(usd.maxRub()).isEqualTo(380_000L);
        assertThat(usd.midpointRub()).isEqualTo(342_000L);

        assertThat(eur.originalCurrency()).isEqualTo(Currency.EUR);
        assertThat(eur.midpointRub()).isEqualTo(285_600L);
    }

    @Test
    void returnsEmptyForMissingOrUnparseableSalary() {
        assertThat(parser.parse(null)).isEmpty();
        assertThat(parser.parse("   ")).isEmpty();
        assertThat(parser.parse("по договорённости")).isEmpty();
    }
}
