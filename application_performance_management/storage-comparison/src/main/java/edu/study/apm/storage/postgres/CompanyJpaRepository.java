package edu.study.apm.storage.postgres;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CompanyJpaRepository extends JpaRepository<CompanyEntity, Long> {
    Optional<CompanyEntity> findByName(String name);

    List<CompanyEntity> findByNameIn(Collection<String> names);

    @Modifying
    @Query("UPDATE CompanyEntity c SET c.industry = :industry WHERE c.name = :name")
    int updateIndustryByName(@Param("name") String name, @Param("industry") String industry);
}
