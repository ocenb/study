package edu.study.apm.vacancies.adapter.in.source;

import edu.study.apm.vacancies.domain.model.Vacancy;
import edu.study.apm.vacancies.domain.port.out.VacancySourcePort;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

@Component("restApiVacancySourceAdapter")
public class RestApiVacancySourceAdapter implements VacancySourcePort {
    private static final ParameterizedTypeReference<List<Vacancy>> VACANCY_LIST = new ParameterizedTypeReference<>() {};

    private final RestTemplate restTemplate;
    private final String endpointUrl;

    public RestApiVacancySourceAdapter(
            RestTemplate restTemplate,
            @Value("${vacancy.hexagonal.rest-url:http://127.0.0.1:${server.port:8080}/mock-habr/api/vacancies}") String endpointUrl
    ) {
        this.restTemplate = restTemplate;
        this.endpointUrl = endpointUrl;
    }

    @Override
    public List<Vacancy> loadVacancies() {
        ResponseEntity<List<Vacancy>> response = restTemplate.exchange(
                endpointUrl,
                HttpMethod.GET,
                null,
                VACANCY_LIST
        );
        List<Vacancy> body = response.getBody();
        return body == null ? List.of() : body;
    }

    @Override
    public String sourceName() {
        return "rest-api:" + endpointUrl;
    }
}
