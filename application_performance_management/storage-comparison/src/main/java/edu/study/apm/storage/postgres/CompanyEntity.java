package edu.study.apm.storage.postgres;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;

@Entity
@Table(name = "companies")
public class CompanyEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "companies_seq")
    @SequenceGenerator(name = "companies_seq", sequenceName = "companies_id_seq", allocationSize = 50)
    private Long id;

    @Column(nullable = false, unique = true, length = 200)
    private String name;

    @Column(nullable = false, length = 120)
    private String industry;

    @Column(name = "employee_range", nullable = false, length = 60)
    private String employeeRange;

    protected CompanyEntity() {}

    public CompanyEntity(String name, String industry, String employeeRange) {
        this.name = name;
        this.industry = industry;
        this.employeeRange = employeeRange;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getIndustry() {
        return industry;
    }

    public String getEmployeeRange() {
        return employeeRange;
    }

    public void setIndustry(String industry) {
        this.industry = industry;
    }
}
