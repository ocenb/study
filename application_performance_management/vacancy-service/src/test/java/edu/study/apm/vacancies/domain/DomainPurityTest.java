package edu.study.apm.vacancies.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class DomainPurityTest {
    private static final Path DOMAIN_ROOT = Path.of("src/main/java/edu/study/apm/vacancies/domain");

    @Test
    void domainPackageHasZeroFrameworkOrInfrastructureImports() throws IOException {
        List<String> violations = new ArrayList<>();
        int checkedFiles = 0;

        try (Stream<Path> stream = Files.walk(DOMAIN_ROOT)) {
            List<Path> javaFiles = stream.filter(path -> path.toString().endsWith(".java")).sorted().toList();
            for (Path file : javaFiles) {
                checkedFiles++;
                for (String line : Files.readAllLines(file)) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("import ")) {
                        String imported = trimmed.substring("import ".length()).replace("static ", "").replace(";", "").trim();
                        boolean allowed = imported.startsWith("java.")
                                || imported.startsWith("edu.study.apm.vacancies.domain.");
                        if (!allowed) {
                            violations.add(file + " -> " + imported);
                        }
                    }
                }
            }
        }

        assertThat(checkedFiles).isGreaterThanOrEqualTo(10);
        assertThat(violations)
                .as("Доменное ядро не должно зависеть от Spring, JPA, Jackson, Jsoup и других библиотек")
                .isEmpty();
    }
}
