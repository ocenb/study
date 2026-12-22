package edu.study.apm.storage.mongo;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

public interface VacancyMongoRepository extends MongoRepository<VacancyDocument, String> {
    @Query("{ 'city': ?0, 'publishedAt': { '$gte': ?1, '$lte': ?2 } }")
    List<VacancyDocument> findByCityAndPublishedAtRange(String city, LocalDate fromDate, LocalDate toDate, Sort sort);

    @Query("{ 'publishedAt': { '$gte': ?0, '$lte': ?1 } }")
    List<VacancyDocument> findByPublishedAtRange(LocalDate fromDate, LocalDate toDate, Sort sort);

    @Query("{ 'skills': ?0, 'publishedAt': { '$gte': ?1, '$lte': ?2 } }")
    List<VacancyDocument> findBySkillAndPublishedAtRange(String skill, LocalDate fromDate, LocalDate toDate, Sort sort);
}
