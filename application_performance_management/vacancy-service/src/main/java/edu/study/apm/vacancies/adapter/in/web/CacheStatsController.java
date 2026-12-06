package edu.study.apm.vacancies.adapter.in.web;

import edu.study.apm.vacancies.application.VacancyCatalogService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.CacheManager;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/cache")
public class CacheStatsController {
    private final VacancyCatalogService catalogService;
    private final CacheManager cacheManager;
    private final String cacheType;
    private final int serverPort;

    public CacheStatsController(
            VacancyCatalogService catalogService,
            CacheManager cacheManager,
            @Value("${spring.cache.type:auto}") String cacheType,
            @Value("${server.port:8080}") int serverPort
    ) {
        this.catalogService = catalogService;
        this.cacheManager = cacheManager;
        this.cacheType = cacheType;
        this.serverPort = serverPort;
    }

    @GetMapping("/stats")
    public CacheStatusResponse stats() {
        return new CacheStatusResponse(
                serverPort,
                cacheType,
                cacheManager.getClass().getSimpleName(),
                catalogService.readStats()
        );
    }

    @PostMapping("/clear")
    public CacheStatusResponse clear() {
        catalogService.evictAllCaches();
        return stats();
    }

    @PostMapping("/reset-stats")
    public CacheStatusResponse resetStats() {
        catalogService.resetReadStats();
        return stats();
    }

    public record CacheStatusResponse(
            int port,
            String configuredCacheType,
            String cacheManagerClass,
            VacancyCatalogService.DbReadStats dbReads
    ) {}
}
