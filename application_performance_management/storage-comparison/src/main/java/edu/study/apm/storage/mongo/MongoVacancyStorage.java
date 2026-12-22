package edu.study.apm.storage.mongo;

import com.mongodb.client.result.UpdateResult;
import edu.study.apm.storage.model.StorageStats;
import edu.study.apm.storage.model.VacancyRecord;
import edu.study.apm.storage.port.VacancyStorageEngine;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;

@Service
public class MongoVacancyStorage implements VacancyStorageEngine {
    private static final Sort DEFAULT_SORT = Sort.by(
            Sort.Order.desc("publishedAt"),
            Sort.Order.asc("_id")
    );

    private final VacancyMongoRepository repository;
    private final MongoTemplate mongoTemplate;

    public MongoVacancyStorage(VacancyMongoRepository repository, MongoTemplate mongoTemplate) {
        this.repository = repository;
        this.mongoTemplate = mongoTemplate;
    }

    @Override
    public String engineName() {
        return "mongo";
    }

    @Override
    public VacancyRecord insertOne(VacancyRecord vacancy) {
        return repository.insert(VacancyDocument.fromRecord(vacancy)).toRecord();
    }

    @Override
    public int insertBatch(List<VacancyRecord> vacancies) {
        if (vacancies == null || vacancies.isEmpty()) {
            return 0;
        }
        List<VacancyDocument> docs = vacancies.stream()
                .map(VacancyDocument::fromRecord)
                .toList();
        return mongoTemplate.insert(docs, VacancyDocument.class).size();
    }

    @Override
    public Optional<VacancyRecord> findById(String id) {
        return repository.findById(id).map(VacancyDocument::toRecord);
    }

    @Override
    public List<VacancyRecord> findByCityAndDateRange(String city, LocalDate fromDate, LocalDate toDate) {
        return repository.findByCityAndPublishedAtRange(city, fromDate, toDate, DEFAULT_SORT).stream()
                .map(VacancyDocument::toRecord)
                .toList();
    }

    @Override
    public List<VacancyRecord> findByDateRange(LocalDate fromDate, LocalDate toDate) {
        return repository.findByPublishedAtRange(fromDate, toDate, DEFAULT_SORT).stream()
                .map(VacancyDocument::toRecord)
                .toList();
    }

    @Override
    public List<VacancyRecord> findBySkillAndDateRange(String skill, LocalDate fromDate, LocalDate toDate) {
        return repository.findBySkillAndPublishedAtRange(skill, fromDate, toDate, DEFAULT_SORT).stream()
                .map(VacancyDocument::toRecord)
                .toList();
    }

    @Override
    public long updateCompanyIndustry(String companyName, String newIndustry) {
        Query query = Query.query(Criteria.where("company.name").is(companyName));
        Update update = Update.update("company.industry", newIndustry);
        UpdateResult result = mongoTemplate.updateMulti(query, update, VacancyDocument.class);
        return result.getModifiedCount();
    }

    @Override
    public void clearAll() {
        mongoTemplate.remove(new Query(), VacancyDocument.class);
    }

    @Override
    public StorageStats stats() {
        long count = repository.count();
        long distinctCompanies = mongoTemplate.findDistinct(new Query(), "company.name", VacancyDocument.class, String.class).size();
        return new StorageStats(engineName(), count, distinctCompanies);
    }

    public Map<String, Object> explainQueries(String sampleId, String city, String skill, LocalDate fromDate, LocalDate toDate) {
        Object mongoFrom = mongoTemplate.getConverter().convertToMongoType(fromDate);
        Object mongoTo = mongoTemplate.getConverter().convertToMongoType(toDate);
        Document byId = runExplain(new Document("_id", sampleId), null);
        Document byCityDate = runExplain(
                new Document("city", city)
                        .append("publishedAt", new Document("$gte", mongoFrom).append("$lte", mongoTo)),
                new Document("publishedAt", -1).append("_id", 1)
        );
        Document bySkillDate = runExplain(
                new Document("skills", skill)
                        .append("publishedAt", new Document("$gte", mongoFrom).append("$lte", mongoTo)),
                new Document("publishedAt", -1).append("_id", 1)
        );
        Document byCompany = runExplain(new Document("company.name", "FinTech Lab"), null);
        List<Document> indexes = mongoTemplate.getCollection("vacancies").listIndexes().into(new java.util.ArrayList<>());
        return Map.of(
                "indexes", indexes,
                "byId", byId,
                "byCityAndDate", byCityDate,
                "bySkillAndDate", bySkillDate,
                "byCompanyName", byCompany
        );
    }

    private Document runExplain(Document filter, Document sort) {
        Document findCmd = new Document("find", "vacancies").append("filter", filter);
        if (sort != null) {
            findCmd.append("sort", sort);
        }
        Document explainCmd = new Document("explain", findCmd).append("verbosity", "executionStats");
        Document raw = mongoTemplate.executeCommand(explainCmd);
        return new Document()
                .append("winningPlan", raw.get("queryPlanner", Document.class).get("winningPlan"))
                .append("executionStats", raw.get("executionStats"));
    }
}
