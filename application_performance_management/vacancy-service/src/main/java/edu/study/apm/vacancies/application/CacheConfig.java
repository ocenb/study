package edu.study.apm.vacancies.application;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import edu.study.apm.vacancies.domain.model.Vacancy;
import edu.study.apm.vacancies.domain.model.VacancyAnalysis;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.cache.RedisCacheManagerBuilderCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;

@Configuration
@EnableCaching
public class CacheConfig {
    public static final String CACHE_VACANCY_BY_ID = "vacancyById";
    public static final String CACHE_VACANCY_ANALYTICS = "vacancyAnalytics";
    public static final String CACHE_VACANCIES_BY_CITY = "vacanciesByCity";

    @Bean
    @ConditionalOnProperty(name = "spring.cache.type", havingValue = "redis")
    public RedisCacheManagerBuilderCustomizer redisCacheManagerBuilderCustomizer(
            @Value("${spring.cache.redis.time-to-live:10m}") Duration ttl,
            @Value("${spring.cache.redis.key-prefix:vacancy-service::}") String keyPrefix
    ) {
        ObjectMapper redisMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        RedisCacheConfiguration baseConfig = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(ttl)
                .prefixCacheNameWith(keyPrefix)
                .disableCachingNullValues();

        Jackson2JsonRedisSerializer<Vacancy> vacancySerializer =
                new Jackson2JsonRedisSerializer<>(redisMapper, Vacancy.class);
        Jackson2JsonRedisSerializer<VacancyAnalysis> analysisSerializer =
                new Jackson2JsonRedisSerializer<>(redisMapper, VacancyAnalysis.class);
        JavaType vacancyListType = redisMapper.getTypeFactory().constructCollectionType(List.class, Vacancy.class);
        Jackson2JsonRedisSerializer<List<Vacancy>> listSerializer =
                new Jackson2JsonRedisSerializer<>(redisMapper, vacancyListType);

        return builder -> builder
                .cacheDefaults(baseConfig)
                .withCacheConfiguration(
                        CACHE_VACANCY_BY_ID,
                        baseConfig.serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(vacancySerializer))
                )
                .withCacheConfiguration(
                        CACHE_VACANCY_ANALYTICS,
                        baseConfig.serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(analysisSerializer))
                )
                .withCacheConfiguration(
                        CACHE_VACANCIES_BY_CITY,
                        baseConfig.serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(listSerializer))
                );
    }
}
