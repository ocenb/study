package edu.study.apm.vacancies.adapter.out.persistence;

import edu.study.apm.vacancies.domain.model.Vacancy;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.LocalDate;

@Entity
@Table(name = "vacancies", indexes = {
        @Index(name = "idx_vacancies_city", columnList = "city")
})
public class VacancyEntity {
    @Id
    @Column(length = 40)
    private String id;

    @Column(nullable = false, length = 300)
    private String url;

    @Column(nullable = false, length = 500)
    private String title;

    @Column(nullable = false, length = 300)
    private String company;

    @Column(length = 200)
    private String salary;

    @Lob
    @Column
    private String requirements;

    @Column(length = 300)
    private String city;

    @Column(name = "published_at", nullable = false)
    private LocalDate publishedAt;

    protected VacancyEntity() {}

    public VacancyEntity(
            String id,
            String url,
            String title,
            String company,
            String salary,
            String requirements,
            String city,
            LocalDate publishedAt
    ) {
        this.id = id;
        this.url = url;
        this.title = title;
        this.company = company;
        this.salary = salary;
        this.requirements = requirements;
        this.city = city;
        this.publishedAt = publishedAt;
    }

    public static VacancyEntity fromDomain(Vacancy vacancy) {
        return new VacancyEntity(
                vacancy.id(),
                vacancy.url(),
                vacancy.title(),
                vacancy.company(),
                vacancy.salary(),
                vacancy.requirements(),
                vacancy.city(),
                vacancy.publishedAt()
        );
    }

    public Vacancy toDomain() {
        return new Vacancy(id, url, title, company, salary, requirements, city, publishedAt);
    }

    public String getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getCompany() {
        return company;
    }

    public String getSalary() {
        return salary;
    }

    public String getRequirements() {
        return requirements;
    }

    public String getCity() {
        return city;
    }

    public LocalDate getPublishedAt() {
        return publishedAt;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public void setCompany(String company) {
        this.company = company;
    }

    public void setSalary(String salary) {
        this.salary = salary;
    }

    public void setRequirements(String requirements) {
        this.requirements = requirements;
    }

    public void setCity(String city) {
        this.city = city;
    }
}
