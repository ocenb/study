package edu.study.apm.vacancies.adapter.in.source;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.study.apm.vacancies.domain.model.Vacancy;
import edu.study.apm.vacancies.domain.port.out.VacancySourcePort;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component("fileVacancySourceAdapter")
public class FileVacancySourceAdapter implements VacancySourcePort {
    private static final TypeReference<List<Vacancy>> VACANCY_LIST = new TypeReference<>() {};

    private final ObjectMapper objectMapper;
    private final Path filePath;

    public FileVacancySourceAdapter(
            ObjectMapper objectMapper,
            @Value("${vacancy.hexagonal.file-path:examples/vacancies-sample.json}") String filePath
    ) {
        this.objectMapper = objectMapper;
        this.filePath = Path.of(filePath);
    }

    @Override
    public List<Vacancy> loadVacancies() {
        try {
            if (!Files.exists(filePath)) {
                throw new IllegalStateException("Файл с вакансиями не найден: " + filePath.toAbsolutePath());
            }
            return objectMapper.readValue(filePath.toFile(), VACANCY_LIST);
        } catch (IOException exception) {
            throw new IllegalStateException("Не удалось прочитать файл с вакансиями: " + filePath, exception);
        }
    }

    @Override
    public String sourceName() {
        return "file:" + filePath.getFileName();
    }
}
