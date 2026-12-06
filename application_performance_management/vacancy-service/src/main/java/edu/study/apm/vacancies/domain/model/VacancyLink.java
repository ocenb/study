package edu.study.apm.vacancies.domain.model;

import java.io.Serializable;
import java.net.URI;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record VacancyLink(String id, String rawUrl) implements Serializable {
    private static final String HABR_HOST = "career.habr.com";
    private static final Pattern VACANCY_PATH = Pattern.compile("(?:/.+)?/vacancies/([1-9][0-9]{0,19})/?");

    public VacancyLink(String id) {
        this(id, "https://" + HABR_HOST + "/vacancies/" + id);
    }

    public static VacancyLink parse(String input) {
        if (input == null || input.isBlank()) {
            throw new IllegalArgumentException("Ожидается ссылка на вакансию вида https://career.habr.com/vacancies/123");
        }
        URI uri;
        try {
            uri = URI.create(input.strip());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Некорректный формат URL вакансии");
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null) {
            throw new IllegalArgumentException("URL должен содержать схему и хост");
        }
        boolean allowedHabr = "https".equalsIgnoreCase(scheme)
                && HABR_HOST.equalsIgnoreCase(host)
                && uri.getUserInfo() == null
                && (uri.getPort() == -1 || uri.getPort() == 443);
        boolean allowedLocal = "http".equalsIgnoreCase(scheme)
                && ("127.0.0.1".equals(host) || "localhost".equalsIgnoreCase(host))
                && uri.getUserInfo() == null;
        if (!allowedHabr && !allowedLocal) {
            throw new IllegalArgumentException("Разрешены только HTTPS-ссылки career.habr.com или локальный mock-стенд");
        }
        String path = uri.getRawPath();
        if (path == null) {
            throw new IllegalArgumentException("Ожидается путь вида /vacancies/123");
        }
        Matcher matcher = VACANCY_PATH.matcher(path);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("Ожидается адрес вакансии вида /vacancies/123");
        }
        String id = matcher.group(1);
        String canonical = allowedHabr
                ? "https://" + HABR_HOST + "/vacancies/" + id
                : uri.getScheme() + "://" + host + (uri.getPort() != -1 ? ":" + uri.getPort() : "") + path;
        return new VacancyLink(id, canonical);
    }

    public String url() {
        return rawUrl;
    }
}
