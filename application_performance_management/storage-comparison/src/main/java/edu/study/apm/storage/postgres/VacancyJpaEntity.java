package edu.study.apm.storage.postgres;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.data.domain.Persistable;

@Entity
@Table(
        name = "pg_vacancies",
        indexes = {
                @Index(name = "idx_pg_vacancies_city_published", columnList = "city, published_at"),
                @Index(name = "idx_pg_vacancies_published", columnList = "published_at"),
                @Index(name = "idx_pg_vacancies_company", columnList = "company_id")
        }
)
public class VacancyJpaEntity implements Persistable<String> {
    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, length = 300)
    private String url;

    @Column(nullable = false, length = 400)
    private String title;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "company_id", nullable = false)
    private CompanyEntity company;

    @Column(nullable = false, length = 120)
    private String city;

    @Column(name = "salary_raw", length = 160)
    private String salaryRaw;

    @Column(name = "salary_min_rub")
    private Long salaryMinRub;

    @Column(name = "salary_max_rub")
    private Long salaryMaxRub;

    @Column(name = "salary_currency", length = 12)
    private String salaryCurrency;

    @Column(name = "remote_allowed", nullable = false)
    private boolean remoteAllowed;

    @Column(nullable = false, length = 40)
    private String grade;

    @Column(name = "published_at", nullable = false)
    private LocalDate publishedAt;

    @Column(name = "extra_attributes_json", length = 2000)
    private String extraAttributesJson;

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            name = "pg_vacancy_skills",
            joinColumns = @JoinColumn(name = "vacancy_id"),
            indexes = {
                    @Index(name = "idx_pg_skills_vacancy", columnList = "vacancy_id"),
                    @Index(name = "idx_pg_skills_skill", columnList = "skill")
            }
    )
    @Column(name = "skill", nullable = false, length = 80)
    private Set<String> skills = new LinkedHashSet<>();

    @Transient
    private boolean newEntity = true;

    protected VacancyJpaEntity() {}

    public VacancyJpaEntity(
            String id,
            String url,
            String title,
            CompanyEntity company,
            String city,
            String salaryRaw,
            Long salaryMinRub,
            Long salaryMaxRub,
            String salaryCurrency,
            boolean remoteAllowed,
            String grade,
            LocalDate publishedAt,
            String extraAttributesJson,
            Set<String> skills
    ) {
        this.id = id;
        this.url = url;
        this.title = title;
        this.company = company;
        this.city = city;
        this.salaryRaw = salaryRaw;
        this.salaryMinRub = salaryMinRub;
        this.salaryMaxRub = salaryMaxRub;
        this.salaryCurrency = salaryCurrency;
        this.remoteAllowed = remoteAllowed;
        this.grade = grade;
        this.publishedAt = publishedAt;
        this.extraAttributesJson = extraAttributesJson;
        this.skills = new LinkedHashSet<>(skills);
        this.newEntity = true;
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return newEntity;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.newEntity = false;
    }

    public String getUrl() {
        return url;
    }

    public String getTitle() {
        return title;
    }

    public CompanyEntity getCompany() {
        return company;
    }

    public String getCity() {
        return city;
    }

    public String getSalaryRaw() {
        return salaryRaw;
    }

    public Long getSalaryMinRub() {
        return salaryMinRub;
    }

    public Long getSalaryMaxRub() {
        return salaryMaxRub;
    }

    public String getSalaryCurrency() {
        return salaryCurrency;
    }

    public boolean isRemoteAllowed() {
        return remoteAllowed;
    }

    public String getGrade() {
        return grade;
    }

    public LocalDate getPublishedAt() {
        return publishedAt;
    }

    public String getExtraAttributesJson() {
        return extraAttributesJson;
    }

    public Set<String> getSkills() {
        return skills;
    }
}
