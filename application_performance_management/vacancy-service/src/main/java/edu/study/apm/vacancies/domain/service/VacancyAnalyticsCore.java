package edu.study.apm.vacancies.domain.service;

import edu.study.apm.vacancies.domain.model.CitySalaryStat;
import edu.study.apm.vacancies.domain.model.SalaryRange;
import edu.study.apm.vacancies.domain.model.SkillCount;
import edu.study.apm.vacancies.domain.model.Vacancy;
import edu.study.apm.vacancies.domain.model.VacancyAnalysis;
import edu.study.apm.vacancies.domain.port.in.AnalyzeVacanciesUseCase;
import edu.study.apm.vacancies.domain.port.out.AnalysisResultPort;
import edu.study.apm.vacancies.domain.port.out.VacancySourcePort;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public class VacancyAnalyticsCore implements AnalyzeVacanciesUseCase {
    private static final int TOP_SKILLS_LIMIT = 10;

    private final VacancySourcePort vacancySource;
    private final AnalysisResultPort resultPublisher;
    private final SalaryParser salaryParser;
    private final Clock clock;

    public VacancyAnalyticsCore(VacancySourcePort vacancySource, AnalysisResultPort resultPublisher) {
        this(vacancySource, resultPublisher, new SalaryParser(), Clock.systemUTC());
    }

    public VacancyAnalyticsCore(
            VacancySourcePort vacancySource,
            AnalysisResultPort resultPublisher,
            SalaryParser salaryParser,
            Clock clock
    ) {
        this.vacancySource = Objects.requireNonNull(vacancySource, "vacancySource");
        this.resultPublisher = Objects.requireNonNull(resultPublisher, "resultPublisher");
        this.salaryParser = Objects.requireNonNull(salaryParser, "salaryParser");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public VacancyAnalysis execute() {
        List<Vacancy> vacancies = vacancySource.loadVacancies();
        VacancyAnalysis analysis = analyze(vacancies, vacancySource.sourceName());
        resultPublisher.publish(analysis);
        return analysis;
    }

    public VacancyAnalysis analyze(List<Vacancy> vacancies, String sourceName) {
        List<Vacancy> safeList = vacancies == null ? List.of() : vacancies;
        List<Long> midpoints = new ArrayList<>();
        Map<String, CityAccumulator> byCityMap = new HashMap<>();
        Map<String, Long> skillCounts = new HashMap<>();

        for (Vacancy vacancy : safeList) {
            if (vacancy == null) {
                continue;
            }
            Optional<SalaryRange> parsedSalary = salaryParser.parse(vacancy.salary());
            Long midpoint = parsedSalary.map(SalaryRange::midpointRub).orElse(null);
            if (midpoint != null) {
                midpoints.add(midpoint);
            }

            String cityKey = normalizeCity(vacancy.city());
            CityAccumulator acc = byCityMap.computeIfAbsent(cityKey, k -> new CityAccumulator());
            acc.total++;
            if (midpoint != null) {
                acc.withSalary++;
                acc.salarySum += midpoint;
            }

            for (String skill : extractSkills(vacancy.requirements())) {
                skillCounts.merge(skill, 1L, Long::sum);
            }
        }

        midpoints.sort(Long::compareTo);
        Long minRub = midpoints.isEmpty() ? null : midpoints.get(0);
        Long maxRub = midpoints.isEmpty() ? null : midpoints.get(midpoints.size() - 1);
        Long avgRub = midpoints.isEmpty() ? null : Math.round(midpoints.stream().mapToLong(Long::longValue).average().orElse(0.0));
        Long medianRub = computeMedian(midpoints);

        List<CitySalaryStat> cityStats = byCityMap.entrySet().stream()
                .map(entry -> {
                    CityAccumulator acc = entry.getValue();
                    Long cityAvg = acc.withSalary == 0 ? null : Math.round((double) acc.salarySum / acc.withSalary);
                    return new CitySalaryStat(entry.getKey(), acc.total, acc.withSalary, cityAvg);
                })
                .sorted(Comparator.comparingLong(CitySalaryStat::vacancyCount).reversed()
                        .thenComparing(CitySalaryStat::city))
                .toList();

        List<SkillCount> topSkills = skillCounts.entrySet().stream()
                .map(entry -> new SkillCount(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparingLong(SkillCount::count).reversed()
                        .thenComparing(SkillCount::skill))
                .limit(TOP_SKILLS_LIMIT)
                .toList();

        return new VacancyAnalysis(
                clock.instant(),
                sourceName,
                safeList.size(),
                midpoints.size(),
                minRub,
                maxRub,
                avgRub,
                medianRub,
                cityStats,
                topSkills
        );
    }

    private Long computeMedian(List<Long> sorted) {
        if (sorted.isEmpty()) {
            return null;
        }
        int mid = sorted.size() / 2;
        if (sorted.size() % 2 == 1) {
            return sorted.get(mid);
        }
        return (sorted.get(mid - 1) + sorted.get(mid)) / 2;
    }

    private String normalizeCity(String city) {
        if (city == null || city.isBlank()) {
            return "Не указан";
        }
        int comma = city.indexOf(',');
        String primary = comma >= 0 ? city.substring(0, comma) : city;
        String trimmed = primary.strip();
        return trimmed.isEmpty() ? "Не указан" : trimmed;
    }

    private Set<String> extractSkills(String requirements) {
        if (requirements == null || requirements.isBlank()) {
            return Set.of();
        }
        String firstLine = requirements.split("\\R", 2)[0];
        String[] parts = firstLine.split("[,;]");
        Set<String> skills = new LinkedHashSet<>();
        for (String part : parts) {
            String cleaned = part.replaceFirst("^[-•*\\s]+", "").strip();
            if (!cleaned.isEmpty() && cleaned.length() <= 40) {
                skills.add(cleaned);
            }
        }
        return skills;
    }

    private static final class CityAccumulator {
        long total;
        long withSalary;
        long salarySum;
    }
}
