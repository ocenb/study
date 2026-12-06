package edu.study.apm.vacancies.application;

import edu.study.apm.vacancies.adapter.out.persistence.VacancyEntity;
import edu.study.apm.vacancies.adapter.out.persistence.VacancyJpaRepository;
import edu.study.apm.vacancies.domain.model.Vacancy;
import edu.study.apm.vacancies.domain.model.VacancyAnalysis;
import edu.study.apm.vacancies.domain.service.SalaryParser;
import edu.study.apm.vacancies.domain.service.VacancyAnalyticsCore;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class VacancyCatalogService {
    private static final Logger log = LoggerFactory.getLogger(VacancyCatalogService.class);

    private final VacancyJpaRepository repository;
    private final VacancyAnalyticsCore analyticsHelper;
    private final AtomicLong dbVacancyByIdReads = new AtomicLong();
    private final AtomicLong dbAnalyticsReads = new AtomicLong();
    private final AtomicLong dbCityReads = new AtomicLong();

    public VacancyCatalogService(VacancyJpaRepository repository) {
        this.repository = repository;
        this.analyticsHelper = new VacancyAnalyticsCore(
                new edu.study.apm.vacancies.domain.port.out.VacancySourcePort() {
                    @Override
                    public List<Vacancy> loadVacancies() {
                        return List.of();
                    }

                    @Override
                    public String sourceName() {
                        return "jpa-database";
                    }
                },
                new edu.study.apm.vacancies.domain.port.out.AnalysisResultPort() {
                    @Override
                    public void publish(VacancyAnalysis analysis) {
                        // Read-only cached summary computation.
                    }

                    @Override
                    public String publisherName() {
                        return "noop";
                    }
                },
                new SalaryParser(),
                Clock.systemUTC()
        );
    }

    @Cacheable(cacheNames = CacheConfig.CACHE_VACANCY_BY_ID, key = "#id")
    @Transactional(readOnly = true)
    public Vacancy findById(String id) {
        long hitNumber = dbVacancyByIdReads.incrementAndGet();
        log.info("DB query #{} for vacancyById({})", hitNumber, id);
        return repository.findById(id)
                .map(VacancyEntity::toDomain)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Вакансия не найдена: " + id));
    }

    @Cacheable(cacheNames = CacheConfig.CACHE_VACANCY_ANALYTICS, key = "'summary'")
    @Transactional(readOnly = true)
    public VacancyAnalysis getAnalyticsSummary() {
        long hitNumber = dbAnalyticsReads.incrementAndGet();
        log.info("DB full-table scan #{} for vacancyAnalytics(summary)", hitNumber);
        List<Vacancy> vacancies = repository.findAll().stream()
                .map(VacancyEntity::toDomain)
                .toList();
        return analyticsHelper.analyze(vacancies, "jpa-database");
    }

    @Cacheable(cacheNames = CacheConfig.CACHE_VACANCIES_BY_CITY, key = "#city.toLowerCase()")
    @Transactional(readOnly = true)
    public List<Vacancy> findByCity(String city) {
        long hitNumber = dbCityReads.incrementAndGet();
        log.info("DB query #{} for vacanciesByCity({})", hitNumber, city);
        return repository.findByCityIgnoreCaseOrderByPublishedAtDescIdAsc(city).stream()
                .map(VacancyEntity::toDomain)
                .toList();
    }

    @Caching(evict = {
            @CacheEvict(cacheNames = CacheConfig.CACHE_VACANCY_BY_ID, key = "#id"),
            @CacheEvict(cacheNames = CacheConfig.CACHE_VACANCY_ANALYTICS, allEntries = true),
            @CacheEvict(cacheNames = CacheConfig.CACHE_VACANCIES_BY_CITY, allEntries = true)
    })
    @Transactional
    public Vacancy updateVacancy(String id, UpdateVacancyRequest request) {
        VacancyEntity entity = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Вакансия не найдена: " + id));
        if (request.title() != null && !request.title().isBlank()) {
            entity.setTitle(request.title().strip());
        }
        if (request.company() != null && !request.company().isBlank()) {
            entity.setCompany(request.company().strip());
        }
        if (request.salary() != null) {
            entity.setSalary(request.salary().isBlank() ? null : request.salary().strip());
        }
        if (request.requirements() != null) {
            entity.setRequirements(request.requirements().isBlank() ? null : request.requirements().strip());
        }
        if (request.city() != null) {
            entity.setCity(request.city().isBlank() ? null : request.city().strip());
        }
        Vacancy saved = repository.saveAndFlush(entity).toDomain();
        log.info("Updated vacancy {} and evicted caches", id);
        return saved;
    }

    @Caching(evict = {
            @CacheEvict(cacheNames = CacheConfig.CACHE_VACANCY_BY_ID, key = "#vacancy.id()"),
            @CacheEvict(cacheNames = CacheConfig.CACHE_VACANCY_ANALYTICS, allEntries = true),
            @CacheEvict(cacheNames = CacheConfig.CACHE_VACANCIES_BY_CITY, allEntries = true)
    })
    @Transactional
    public Vacancy saveOrUpdate(Vacancy vacancy) {
        return repository.saveAndFlush(VacancyEntity.fromDomain(vacancy)).toDomain();
    }

    @CacheEvict(
            cacheNames = {
                    CacheConfig.CACHE_VACANCY_BY_ID,
                    CacheConfig.CACHE_VACANCY_ANALYTICS,
                    CacheConfig.CACHE_VACANCIES_BY_CITY
            },
            allEntries = true
    )
    public void evictAllCaches() {
        log.info("Evicted all vacancy caches");
    }

    public DbReadStats readStats() {
        return new DbReadStats(
                dbVacancyByIdReads.get(),
                dbAnalyticsReads.get(),
                dbCityReads.get(),
                dbVacancyByIdReads.get() + dbAnalyticsReads.get() + dbCityReads.get()
        );
    }

    public void resetReadStats() {
        dbVacancyByIdReads.set(0);
        dbAnalyticsReads.set(0);
        dbCityReads.set(0);
    }

    public record UpdateVacancyRequest(
            String title,
            String company,
            String salary,
            String requirements,
            String city
    ) {}

    public record DbReadStats(
            long vacancyByIdQueries,
            long analyticsQueries,
            long cityQueries,
            long totalDbQueries
    ) {}
}
