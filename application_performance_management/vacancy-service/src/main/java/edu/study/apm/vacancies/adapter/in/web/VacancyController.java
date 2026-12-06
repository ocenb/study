package edu.study.apm.vacancies.adapter.in.web;

import edu.study.apm.vacancies.application.VacancyCatalogService;
import edu.study.apm.vacancies.domain.model.Vacancy;
import edu.study.apm.vacancies.domain.model.VacancyAnalysis;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/vacancies")
public class VacancyController {
    private final VacancyCatalogService catalogService;

    public VacancyController(VacancyCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping("/{id}")
    public Vacancy getById(@PathVariable String id) {
        return catalogService.findById(id);
    }

    @GetMapping("/analytics")
    public VacancyAnalysis getAnalytics() {
        return catalogService.getAnalyticsSummary();
    }

    @GetMapping
    public List<Vacancy> getByCity(@RequestParam(defaultValue = "Москва") String city) {
        return catalogService.findByCity(city);
    }

    @PutMapping("/{id}")
    public Vacancy update(@PathVariable String id, @RequestBody VacancyCatalogService.UpdateVacancyRequest request) {
        return catalogService.updateVacancy(id, request);
    }
}
