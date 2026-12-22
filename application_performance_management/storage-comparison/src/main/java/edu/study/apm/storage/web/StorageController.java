package edu.study.apm.storage.web;

import edu.study.apm.storage.model.StorageStats;
import edu.study.apm.storage.model.VacancyRecord;
import edu.study.apm.storage.mongo.MongoVacancyStorage;
import edu.study.apm.storage.port.VacancyStorageEngine;
import edu.study.apm.storage.postgres.PostgresVacancyStorage;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/storage/{engine}")
public class StorageController {
    private final PostgresVacancyStorage postgresStorage;
    private final MongoVacancyStorage mongoStorage;

    public StorageController(PostgresVacancyStorage postgresStorage, MongoVacancyStorage mongoStorage) {
        this.postgresStorage = postgresStorage;
        this.mongoStorage = mongoStorage;
    }

    @PostMapping("/vacancies")
    @ResponseStatus(HttpStatus.CREATED)
    public VacancyRecord insertOne(@PathVariable String engine, @RequestBody VacancyRecord vacancy) {
        return resolve(engine).insertOne(vacancy);
    }

    @PostMapping("/vacancies/batch")
    @ResponseStatus(HttpStatus.CREATED)
    public BatchInsertResponse insertBatch(@PathVariable String engine, @RequestBody List<VacancyRecord> vacancies) {
        int inserted = resolve(engine).insertBatch(vacancies);
        return new BatchInsertResponse(engine, inserted);
    }

    @GetMapping("/vacancies/{id}")
    public VacancyRecord findById(@PathVariable String engine, @PathVariable String id) {
        return resolve(engine).findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Вакансия не найдена: " + id));
    }

    @GetMapping("/vacancies")
    public List<VacancyRecord> findFiltered(
            @PathVariable String engine,
            @RequestParam(required = false) String city,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
    ) {
        VacancyStorageEngine storage = resolve(engine);
        if (city != null && !city.isBlank()) {
            return storage.findByCityAndDateRange(city, from, to);
        }
        return storage.findByDateRange(from, to);
    }

    @GetMapping("/vacancies/by-skill")
    public List<VacancyRecord> findBySkill(
            @PathVariable String engine,
            @RequestParam String skill,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
    ) {
        return resolve(engine).findBySkillAndDateRange(skill, from, to);
    }

    @PutMapping("/companies/{companyName}/industry")
    public CompanyUpdateResponse updateCompanyIndustry(
            @PathVariable String engine,
            @PathVariable String companyName,
            @RequestBody IndustryUpdateRequest request
    ) {
        long updated = resolve(engine).updateCompanyIndustry(companyName, request.industry());
        return new CompanyUpdateResponse(engine, companyName, request.industry(), updated);
    }

    @DeleteMapping("/vacancies")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void clearAll(@PathVariable String engine) {
        resolve(engine).clearAll();
    }

    @GetMapping("/stats")
    public StorageStats stats(@PathVariable String engine) {
        return resolve(engine).stats();
    }

    @GetMapping("/explain")
    public Map<String, Object> explainMongo(
            @PathVariable String engine,
            @RequestParam String sampleId,
            @RequestParam String city,
            @RequestParam String skill,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to
    ) {
        if (!"mongo".equalsIgnoreCase(engine)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Endpoint explain доступен для mongo");
        }
        return mongoStorage.explainQueries(sampleId, city, skill, from, to);
    }

    private VacancyStorageEngine resolve(String engine) {
        return switch (engine.toLowerCase()) {
            case "postgres", "pg" -> postgresStorage;
            case "mongo", "mongodb" -> mongoStorage;
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "engine должен быть postgres или mongo");
        };
    }

    public record BatchInsertResponse(String engine, int insertedCount) {}

    public record IndustryUpdateRequest(String industry) {}

    public record CompanyUpdateResponse(String engine, String companyName, String newIndustry, long modifiedRecords) {}
}
