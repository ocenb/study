package edu.study.apm.storage.postgres;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VacancyJpaRepository extends JpaRepository<VacancyJpaEntity, String> {
    @Query("""
            SELECT DISTINCT v FROM VacancyJpaEntity v
            JOIN FETCH v.company
            LEFT JOIN FETCH v.skills
            WHERE v.id = :id
            """)
    Optional<VacancyJpaEntity> findDetailedById(@Param("id") String id);

    @Query("""
            SELECT DISTINCT v FROM VacancyJpaEntity v
            JOIN FETCH v.company
            LEFT JOIN FETCH v.skills
            WHERE v.city = :city
              AND v.publishedAt >= :fromDate
              AND v.publishedAt <= :toDate
            ORDER BY v.publishedAt DESC, v.id ASC
            """)
    List<VacancyJpaEntity> findByCityAndDateRange(
            @Param("city") String city,
            @Param("fromDate") LocalDate fromDate,
            @Param("toDate") LocalDate toDate
    );

    @Query("""
            SELECT DISTINCT v FROM VacancyJpaEntity v
            JOIN FETCH v.company
            LEFT JOIN FETCH v.skills
            WHERE v.publishedAt >= :fromDate
              AND v.publishedAt <= :toDate
            ORDER BY v.publishedAt DESC, v.id ASC
            """)
    List<VacancyJpaEntity> findByDateRange(
            @Param("fromDate") LocalDate fromDate,
            @Param("toDate") LocalDate toDate
    );

    @Query("""
            SELECT DISTINCT v FROM VacancyJpaEntity v
            JOIN FETCH v.company
            LEFT JOIN FETCH v.skills
            WHERE v.publishedAt >= :fromDate
              AND v.publishedAt <= :toDate
              AND EXISTS (SELECT 1 FROM v.skills s WHERE s = :skill)
            ORDER BY v.publishedAt DESC, v.id ASC
            """)
    List<VacancyJpaEntity> findBySkillAndDateRange(
            @Param("skill") String skill,
            @Param("fromDate") LocalDate fromDate,
            @Param("toDate") LocalDate toDate
    );
}
