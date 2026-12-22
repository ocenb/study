package edu.study.apm.storage.port;

import edu.study.apm.storage.model.StorageStats;
import edu.study.apm.storage.model.VacancyRecord;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface VacancyStorageEngine {
    String engineName();

    VacancyRecord insertOne(VacancyRecord vacancy);

    int insertBatch(List<VacancyRecord> vacancies);

    Optional<VacancyRecord> findById(String id);

    List<VacancyRecord> findByCityAndDateRange(String city, LocalDate fromDate, LocalDate toDate);

    List<VacancyRecord> findByDateRange(LocalDate fromDate, LocalDate toDate);

    List<VacancyRecord> findBySkillAndDateRange(String skill, LocalDate fromDate, LocalDate toDate);

    long updateCompanyIndustry(String companyName, String newIndustry);

    void clearAll();

    StorageStats stats();
}
