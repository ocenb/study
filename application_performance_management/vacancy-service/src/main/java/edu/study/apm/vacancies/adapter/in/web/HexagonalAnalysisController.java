package edu.study.apm.vacancies.adapter.in.web;

import edu.study.apm.vacancies.adapter.in.source.FileVacancySourceAdapter;
import edu.study.apm.vacancies.adapter.in.source.JpaVacancySourceAdapter;
import edu.study.apm.vacancies.adapter.in.source.RestApiVacancySourceAdapter;
import edu.study.apm.vacancies.adapter.out.persistence.AnalysisReportEntity;
import edu.study.apm.vacancies.adapter.out.persistence.AnalysisReportJpaRepository;
import edu.study.apm.vacancies.adapter.out.persistence.JpaAnalysisResultAdapter;
import edu.study.apm.vacancies.adapter.out.web.RestAnalysisResultAdapter;
import edu.study.apm.vacancies.domain.model.VacancyAnalysis;
import edu.study.apm.vacancies.domain.port.out.AnalysisResultPort;
import edu.study.apm.vacancies.domain.port.out.VacancySourcePort;
import edu.study.apm.vacancies.domain.service.VacancyAnalyticsCore;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/hexagonal")
public class HexagonalAnalysisController {
    private final FileVacancySourceAdapter fileSource;
    private final RestApiVacancySourceAdapter restSource;
    private final JpaVacancySourceAdapter jpaSource;
    private final JpaAnalysisResultAdapter jpaPublisher;
    private final AnalysisReportJpaRepository reportRepository;

    public HexagonalAnalysisController(
            FileVacancySourceAdapter fileSource,
            RestApiVacancySourceAdapter restSource,
            JpaVacancySourceAdapter jpaSource,
            JpaAnalysisResultAdapter jpaPublisher,
            AnalysisReportJpaRepository reportRepository
    ) {
        this.fileSource = fileSource;
        this.restSource = restSource;
        this.jpaSource = jpaSource;
        this.jpaPublisher = jpaPublisher;
        this.reportRepository = reportRepository;
    }

    @PostMapping("/analyze")
    public HexagonalRunResponse analyze(
            @RequestParam(defaultValue = "file") String source,
            @RequestParam(defaultValue = "rest") String output
    ) {
        VacancySourcePort sourcePort = switch (source.toLowerCase()) {
            case "file" -> fileSource;
            case "rest" -> restSource;
            case "db", "jpa" -> jpaSource;
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "source должен быть file, rest или db"
            );
        };

        AnalysisResultPort outputPort = switch (output.toLowerCase()) {
            case "db", "jpa" -> jpaPublisher;
            case "rest" -> new RestAnalysisResultAdapter();
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "output должен быть rest или db"
            );
        };

        VacancyAnalyticsCore core = new VacancyAnalyticsCore(sourcePort, outputPort);
        VacancyAnalysis analysis = core.execute();
        return new HexagonalRunResponse(
                sourcePort.sourceName(),
                outputPort.publisherName(),
                analysis
        );
    }

    @GetMapping("/reports")
    public List<SavedReportSummary> savedReports() {
        return reportRepository.findTop10ByOrderByGeneratedAtDesc().stream()
                .map(SavedReportSummary::fromEntity)
                .toList();
    }

    public record HexagonalRunResponse(
            String sourceAdapter,
            String outputAdapter,
            VacancyAnalysis analysis
    ) {}

    public record SavedReportSummary(
            UUID id,
            String sourceName,
            long totalVacancies,
            long vacanciesWithSalary,
            Long averageSalaryRub,
            Long medianSalaryRub
    ) {
        static SavedReportSummary fromEntity(AnalysisReportEntity entity) {
            return new SavedReportSummary(
                    entity.getId(),
                    entity.getSourceName(),
                    entity.getTotalVacancies(),
                    entity.getVacanciesWithSalary(),
                    entity.getAverageSalaryRub(),
                    entity.getMedianSalaryRub()
            );
        }
    }
}
