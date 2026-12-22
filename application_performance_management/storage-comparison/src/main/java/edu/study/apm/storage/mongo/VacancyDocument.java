package edu.study.apm.storage.mongo;

import edu.study.apm.storage.model.CompanyInfo;
import edu.study.apm.storage.model.SalaryInfo;
import edu.study.apm.storage.model.VacancyRecord;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "vacancies")
@CompoundIndexes({
        @CompoundIndex(name = "idx_mongo_city_published", def = "{'city': 1, 'publishedAt': -1}"),
        @CompoundIndex(name = "idx_mongo_skills_published", def = "{'skills': 1, 'publishedAt': -1}"),
        @CompoundIndex(name = "idx_mongo_company_name", def = "{'company.name': 1}")
})
public class VacancyDocument {
    @Id
    private String id;
    private String url;
    private String title;
    private CompanyInfo company;
    private String city;
    private SalaryInfo salary;
    private List<String> skills;
    private boolean remoteAllowed;
    private String grade;

    @Indexed(name = "idx_mongo_published")
    private LocalDate publishedAt;

    private Map<String, String> extraAttributes;

    protected VacancyDocument() {}

    public VacancyDocument(
            String id,
            String url,
            String title,
            CompanyInfo company,
            String city,
            SalaryInfo salary,
            List<String> skills,
            boolean remoteAllowed,
            String grade,
            LocalDate publishedAt,
            Map<String, String> extraAttributes
    ) {
        this.id = id;
        this.url = url;
        this.title = title;
        this.company = company;
        this.city = city;
        this.salary = salary;
        this.skills = skills == null ? List.of() : List.copyOf(skills);
        this.remoteAllowed = remoteAllowed;
        this.grade = grade;
        this.publishedAt = publishedAt;
        this.extraAttributes = extraAttributes == null ? Map.of() : Map.copyOf(extraAttributes);
    }

    public static VacancyDocument fromRecord(VacancyRecord record) {
        return new VacancyDocument(
                record.id(),
                record.url(),
                record.title(),
                record.company(),
                record.city(),
                record.salary(),
                record.skills(),
                record.remoteAllowed(),
                record.grade(),
                record.publishedAt(),
                record.extraAttributes()
        );
    }

    public VacancyRecord toRecord() {
        return new VacancyRecord(
                id,
                url,
                title,
                company,
                city,
                salary,
                skills == null ? List.of() : skills,
                remoteAllowed,
                grade,
                publishedAt,
                extraAttributes == null ? Map.of() : extraAttributes
        );
    }

    public String getId() {
        return id;
    }

    public CompanyInfo getCompany() {
        return company;
    }
}
