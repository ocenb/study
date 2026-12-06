package edu.study.apm.vacancies.adapter.out.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "analysis_reports")
public class AnalysisReportEntity {
    @Id
    private UUID id;

    @Column(nullable = false)
    private Instant generatedAt;

    @Column(nullable = false, length = 120)
    private String sourceName;

    @Column(nullable = false)
    private long totalVacancies;

    @Column(nullable = false)
    private long vacanciesWithSalary;

    private Long minSalaryRub;
    private Long maxSalaryRub;
    private Long averageSalaryRub;
    private Long medianSalaryRub;

    @Lob
    @Column(nullable = false)
    private String payloadJson;

    protected AnalysisReportEntity() {}

    public AnalysisReportEntity(
            UUID id,
            Instant generatedAt,
            String sourceName,
            long totalVacancies,
            long vacanciesWithSalary,
            Long minSalaryRub,
            Long maxSalaryRub,
            Long averageSalaryRub,
            Long medianSalaryRub,
            String payloadJson
    ) {
        this.id = id;
        this.generatedAt = generatedAt;
        this.sourceName = sourceName;
        this.totalVacancies = totalVacancies;
        this.vacanciesWithSalary = vacanciesWithSalary;
        this.minSalaryRub = minSalaryRub;
        this.maxSalaryRub = maxSalaryRub;
        this.averageSalaryRub = averageSalaryRub;
        this.medianSalaryRub = medianSalaryRub;
        this.payloadJson = payloadJson;
    }

    public UUID getId() {
        return id;
    }

    public Instant getGeneratedAt() {
        return generatedAt;
    }

    public String getSourceName() {
        return sourceName;
    }

    public long getTotalVacancies() {
        return totalVacancies;
    }

    public long getVacanciesWithSalary() {
        return vacanciesWithSalary;
    }

    public Long getMinSalaryRub() {
        return minSalaryRub;
    }

    public Long getMaxSalaryRub() {
        return maxSalaryRub;
    }

    public Long getAverageSalaryRub() {
        return averageSalaryRub;
    }

    public Long getMedianSalaryRub() {
        return medianSalaryRub;
    }

    public String getPayloadJson() {
        return payloadJson;
    }
}
