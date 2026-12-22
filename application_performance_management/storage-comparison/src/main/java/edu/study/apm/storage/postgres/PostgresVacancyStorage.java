package edu.study.apm.storage.postgres;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.study.apm.storage.model.CompanyInfo;
import edu.study.apm.storage.model.SalaryInfo;
import edu.study.apm.storage.model.StorageStats;
import edu.study.apm.storage.model.VacancyRecord;
import edu.study.apm.storage.port.VacancyStorageEngine;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PostgresVacancyStorage implements VacancyStorageEngine {
    private static final TypeReference<Map<String, String>> MAP_TYPE = new TypeReference<>() {};

    private final VacancyJpaRepository vacancyRepository;
    private final CompanyJpaRepository companyRepository;
    private final EntityManager entityManager;
    private final ObjectMapper objectMapper;

    public PostgresVacancyStorage(
            VacancyJpaRepository vacancyRepository,
            CompanyJpaRepository companyRepository,
            EntityManager entityManager,
            ObjectMapper objectMapper
    ) {
        this.vacancyRepository = vacancyRepository;
        this.companyRepository = companyRepository;
        this.entityManager = entityManager;
        this.objectMapper = objectMapper;
    }

    @Override
    public String engineName() {
        return "postgres";
    }

    @Override
    @Transactional
    public VacancyRecord insertOne(VacancyRecord vacancy) {
        CompanyEntity company = companyRepository.findByName(vacancy.company().name())
                .orElseGet(() -> companyRepository.saveAndFlush(new CompanyEntity(
                        vacancy.company().name(),
                        vacancy.company().industry(),
                        vacancy.company().employeeRange()
                )));
        VacancyJpaEntity saved = vacancyRepository.saveAndFlush(toEntity(vacancy, company));
        return toRecord(saved);
    }

    @Override
    @Transactional
    public int insertBatch(List<VacancyRecord> vacancies) {
        if (vacancies == null || vacancies.isEmpty()) {
            return 0;
        }
        Map<String, CompanyInfo> requestedCompanies = new LinkedHashMap<>();
        for (VacancyRecord record : vacancies) {
            requestedCompanies.putIfAbsent(record.company().name(), record.company());
        }

        Map<String, CompanyEntity> companiesByName = new HashMap<>();
        for (CompanyEntity existing : companyRepository.findByNameIn(requestedCompanies.keySet())) {
            companiesByName.put(existing.getName(), existing);
        }

        List<CompanyEntity> missingCompanies = new ArrayList<>();
        for (CompanyInfo info : requestedCompanies.values()) {
            if (!companiesByName.containsKey(info.name())) {
                CompanyEntity created = new CompanyEntity(info.name(), info.industry(), info.employeeRange());
                missingCompanies.add(created);
                companiesByName.put(info.name(), created);
            }
        }
        if (!missingCompanies.isEmpty()) {
            for (CompanyEntity persisted : companyRepository.saveAllAndFlush(missingCompanies)) {
                companiesByName.put(persisted.getName(), persisted);
            }
        }

        List<VacancyJpaEntity> batch = new ArrayList<>(vacancies.size());
        for (VacancyRecord record : vacancies) {
            batch.add(toEntity(record, companiesByName.get(record.company().name())));
        }
        vacancyRepository.saveAllAndFlush(batch);
        entityManager.clear();
        return batch.size();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<VacancyRecord> findById(String id) {
        return vacancyRepository.findDetailedById(id).map(this::toRecord);
    }

    @Override
    @Transactional(readOnly = true)
    public List<VacancyRecord> findByCityAndDateRange(String city, LocalDate fromDate, LocalDate toDate) {
        return vacancyRepository.findByCityAndDateRange(city, fromDate, toDate).stream()
                .map(this::toRecord)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<VacancyRecord> findByDateRange(LocalDate fromDate, LocalDate toDate) {
        return vacancyRepository.findByDateRange(fromDate, toDate).stream()
                .map(this::toRecord)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<VacancyRecord> findBySkillAndDateRange(String skill, LocalDate fromDate, LocalDate toDate) {
        return vacancyRepository.findBySkillAndDateRange(skill, fromDate, toDate).stream()
                .map(this::toRecord)
                .toList();
    }

    @Override
    @Transactional
    public long updateCompanyIndustry(String companyName, String newIndustry) {
        return companyRepository.updateIndustryByName(companyName, newIndustry);
    }

    @Override
    @Transactional
    public void clearAll() {
        entityManager.createNativeQuery("DELETE FROM pg_vacancy_skills").executeUpdate();
        entityManager.createNativeQuery("DELETE FROM pg_vacancies").executeUpdate();
        entityManager.createNativeQuery("DELETE FROM companies").executeUpdate();
        entityManager.flush();
        entityManager.clear();
    }

    @Override
    @Transactional(readOnly = true)
    public StorageStats stats() {
        return new StorageStats(engineName(), vacancyRepository.count(), companyRepository.count());
    }

    private VacancyJpaEntity toEntity(VacancyRecord record, CompanyEntity company) {
        SalaryInfo salary = record.salary();
        Set<String> skills = record.skills() == null ? Set.of() : new LinkedHashSet<>(record.skills());
        return new VacancyJpaEntity(
                record.id(),
                record.url(),
                record.title(),
                company,
                record.city(),
                salary == null ? null : salary.raw(),
                salary == null ? null : salary.minRub(),
                salary == null ? null : salary.maxRub(),
                salary == null ? null : salary.currency(),
                record.remoteAllowed(),
                record.grade(),
                record.publishedAt(),
                serializeExtras(record.extraAttributes()),
                skills
        );
    }

    private VacancyRecord toRecord(VacancyJpaEntity entity) {
        CompanyEntity c = entity.getCompany();
        SalaryInfo salary = entity.getSalaryRaw() == null && entity.getSalaryMinRub() == null && entity.getSalaryMaxRub() == null
                ? null
                : new SalaryInfo(entity.getSalaryRaw(), entity.getSalaryMinRub(), entity.getSalaryMaxRub(), entity.getSalaryCurrency());
        return new VacancyRecord(
                entity.getId(),
                entity.getUrl(),
                entity.getTitle(),
                new CompanyInfo(c.getName(), c.getIndustry(), c.getEmployeeRange()),
                entity.getCity(),
                salary,
                List.copyOf(entity.getSkills()),
                entity.isRemoteAllowed(),
                entity.getGrade(),
                entity.getPublishedAt(),
                deserializeExtras(entity.getExtraAttributesJson())
        );
    }

    private String serializeExtras(Map<String, String> extras) {
        if (extras == null || extras.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(extras);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to serialize extraAttributes", exception);
        }
    }

    private Map<String, String> deserializeExtras(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(json, MAP_TYPE);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Failed to deserialize extraAttributes", exception);
        }
    }
}
