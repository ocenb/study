# Гексагональная архитектура (Ports & Adapters) в сервисе анализа вакансий

Бизнес-ядро анализа зарплат и требований вакансий выделено в пакет [domain](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/) без единой зависимости от Spring, JPA, Jackson или Jsoup (**14 файлов, 0 нарушений импорта**). Для входного порта `VacancySourcePort` реализованы три независимых адаптера (JSON-файл, REST API через `RestTemplate`, база данных через `JpaRepository`), для выходного порта `AnalysisResultPort` — два адаптера (сохранение в БД и возврат через `@RestController`). Все **9 модульных тестов ядра** выполняются без запуска Spring-контекста за **0,755 с** (из них `SalaryParserTest` и `DomainPurityTest` — по **13–17 мс**), против **5,58 с** у интеграционных тестов со Spring Boot.

## 1. Структура слоёв Hexagonal Architecture

```mermaid
flowchart LR
    FileAdapter["FileVacancySourceAdapter<br/>(JSON-файл)"] --> SourcePort
    RestInAdapter["RestApiVacancySourceAdapter<br/>(RestTemplate)"] --> SourcePort
    JpaInAdapter["JpaVacancySourceAdapter<br/>(VacancyJpaRepository)"] --> SourcePort

    subgraph Domain["Чистое доменное ядро (только java.*)"]
        SourcePort(("VacancySourcePort")) --> Core["VacancyAnalyticsCore<br/>+ SalaryParser"]
        Core --> ResultPort(("AnalysisResultPort"))
    end

    ResultPort --> JpaOutAdapter["JpaAnalysisResultAdapter<br/>(AnalysisReportJpaRepository)"]
    ResultPort --> RestOutAdapter["RestAnalysisResultAdapter<br/>(@RestController JSON)"]
```

### Чистое доменное ядро (`domain/`)

Ядро решает прикладную задачу: разбирает текстовые зарплатные вилки (`от 260 000 до 340 000 ₽`, `от 180 000 ₽`, `до 220 000 ₽`, `от 3 200 до 4 000 $`, `от 2 800 €`), нормализует их к рублям, вычисляет минимум, максимум, среднюю и медианную зарплату, группирует статистику по городам и собирает топ-10 навыков из требований.

- **Модели**: [Vacancy.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/model/Vacancy.java), [SalaryRange.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/model/SalaryRange.java), [Currency.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/model/Currency.java), [VacancyAnalysis.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/model/VacancyAnalysis.java), [CitySalaryStat.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/model/CitySalaryStat.java), [SkillCount.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/model/SkillCount.java).
- **Логика**: [SalaryParser.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/service/SalaryParser.java) и [VacancyAnalyticsCore.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/service/VacancyAnalyticsCore.java).
- **Порты**:
  - Входной use-case: [AnalyzeVacanciesUseCase.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/port/in/AnalyzeVacanciesUseCase.java).
  - Порт исходных данных: [VacancySourcePort.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/port/out/VacancySourcePort.java) (`loadVacancies()`, `sourceName()`).
  - Порт вывода результата: [AnalysisResultPort.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/domain/port/out/AnalysisResultPort.java) (`publish(VacancyAnalysis)`, `publisherName()`).

Чистота ядра проверяется автоматически при каждой сборке в [DomainPurityTest.java](../vacancy-service/src/test/java/edu/study/apm/vacancies/domain/DomainPurityTest.java): тест обходит все 14 `.java`-файлов в `domain/` и подтверждает, что каждый `import` относится только к `java.*` или `edu.study.apm.vacancies.domain.*`. Полный аудит сохранён в [domain-imports-audit.json](evidence/domain-imports-audit.json).

### Адаптеры (`adapter/`)

| Порт | Адаптер | Инфраструктурная зависимость | Назначение |
| --- | --- | --- | --- |
| `VacancySourcePort` | [FileVacancySourceAdapter.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/adapter/in/source/FileVacancySourceAdapter.java) | `java.nio.file`, Jackson `ObjectMapper` | Читает список вакансий из локального JSON-файла [vacancies-sample.json](../vacancy-service/examples/vacancies-sample.json) |
| `VacancySourcePort` | [RestApiVacancySourceAdapter.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/adapter/in/source/RestApiVacancySourceAdapter.java) | Spring `RestTemplate` | Загружает вакансии по HTTP из внешнего REST API |
| `VacancySourcePort` | [JpaVacancySourceAdapter.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/adapter/in/source/JpaVacancySourceAdapter.java) | Spring Data `JpaRepository` | Извлекает сохранённые вакансии из БД H2 |
| `AnalysisResultPort` | [JpaAnalysisResultAdapter.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/adapter/out/persistence/JpaAnalysisResultAdapter.java) | `AnalysisReportJpaRepository`, Jackson | Сохраняет снимок отчёта в таблицу `analysis_reports` |
| `AnalysisResultPort` | [RestAnalysisResultAdapter.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/adapter/out/web/RestAnalysisResultAdapter.java) | Используется `@RestController` | Передаёт результат напрямую в HTTP-ответ без записи в БД |

Контроллер [HexagonalAnalysisController.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/adapter/in/web/HexagonalAnalysisController.java) принимает параметры `?source=file|rest|db&output=rest|db`, собирает `new VacancyAnalyticsCore(sourcePort, outputPort)` и вызывает `core.execute()`, демонстрируя подмену адаптеров без изменения ни одной строки в ядре.

## 2. Независимое тестирование без Spring

Модульные тесты ядра не используют `@SpringBootTest`, БД, HTTP-сервер или контейнер зависимостей:

- [VacancyAnalyticsCoreTest.java](../vacancy-service/src/test/java/edu/study/apm/vacancies/domain/VacancyAnalyticsCoreTest.java) подставляет Mockito-моки `VacancySourcePort` и `AnalysisResultPort` с фиксированным `Clock.fixed(...)`, проверяет расчёт средней и медианной зарплаты (включая конвертацию USD/EUR и вакансии без зарплаты), а в отдельном тесте заменяет моки на анонимные in-memory адаптеры.
- [SalaryParserTest.java](../vacancy-service/src/test/java/edu/study/apm/vacancies/domain/SalaryParserTest.java) проверяет разбор рублёвых, долларовых и евровых форматов, неразрывных пробелов и пустых строк.
- [DomainPurityTest.java](../vacancy-service/src/test/java/edu/study/apm/vacancies/domain/DomainPurityTest.java) гарантирует отсутствие фреймворковых импортов в `domain/`.

### Сравнение времени выполнения тестов (JUnit 5 / Maven Surefire)

| Набор тестов | Тип | Тестов | Ошибок | Время, с |
| --- | --- | ---: | ---: | ---: |
| `DomainPurityTest` | Чистый JUnit (без Spring) | 1 | 0 | 0,017 |
| `SalaryParserTest` | Чистый JUnit (без Spring) | 5 | 0 | 0,013 |
| `VacancyAnalyticsCoreTest` | Чистый JUnit + Mockito (без Spring) | 3 | 0 | 0,725 |
| **Итого доменное ядро** | **Без Spring-контекста** | **9** | **0** | **0,755** |
| `AdaptersIntegrationTest` | `@SpringBootTest` + MockMvc + H2 | 2 | 0 | 0,548 |
| `CachingIntegrationTest` | `@SpringBootTest` + Caffeine + H2 | 1 | 0 | 0,534 |
| `ParseDeliveryTest` | `@SpringBootTest(RANDOM_PORT)` + WebSocket | 2 | 0 | 4,498 |
| **Итого адаптеры** | **Со Spring Boot** | **5** | **0** | **5,580** |

Запуск `VacancyAnalyticsCoreTest` включает разовую инициализацию Mockito-агента (~0,7 с), а сами проверки логики выполняются за миллисекунды. Логи прогонов сохранены в [pure-domain-tests.log](evidence/pure-domain-tests.log) и [all-tests.log](evidence/all-tests.log).

## 3. Проверка подмены адаптеров на работающем сервисе

При обращении к `POST /api/hexagonal/analyze` с разными парами адаптеров одно и то же ядро `VacancyAnalyticsCore` обработало данные из всех трёх источников и направило результат в выбранный приёмник ([hexagonal-evidence.json](evidence/hexagonal-evidence.json)):

| Комбинация (`source → output`) | Вакансий / с зарплатой | Средняя, ₽ | Медиана, ₽ | Запись в `analysis_reports` |
| --- | ---: | ---: | ---: | --- |
| `file` → `rest` | 6 / 5 | 265 520 | 285 600 | Нет (только JSON-ответ) |
| `file` → `db` | 6 / 5 | 265 520 | 285 600 | Да (сохранена запись #1) |
| `rest` → `rest` | 4 / 4 | 260 500 | 260 000 | Нет (данные получены через `RestTemplate`) |
| `db` → `db` | 20 / 17 | 248 976 | 260 000 | Да (сохранена запись #2) |

После четырёх вызовов `GET /api/hexagonal/reports` вернул ровно **2 записи** — только те запуски, где использовался `JpaAnalysisResultAdapter`.

## 4. Аналитический вывод

- **Изоляция бизнес-логики подтверждена формально**: 14 классов пакета `domain` не содержат ни одной аннотации или импорта Spring, JPA, Jackson или Jsoup, что контролируется тестом `DomainPurityTest`.
- **Замена адаптеров не требует правок в ядре**: подключение нового источника данных (файл, REST API, БД, в перспективе брокер сообщений или CSV) или нового канала вывода (JPA, HTTP, WebSocket, Prometheus) сводится к реализации одного интерфейса из 2 методов.
- **Быстрые и детерминированные тесты**: передача `VacancySourcePort`, `AnalysisResultPort` и `Clock` через конструктор позволяет проверять граничные случаи расчёта зарплат и навыков за миллисекунды без подъёма Spring-контекста, базы данных и сети.
- **Оправданная цена абстракции**: для простых CRUD-операций без расчётов лишние порты и мапперы добавляют шаблонный код, поэтому гексагональное разделение наиболее полезно именно вокруг нетривиальной доменной логики (парсинг валют, агрегация и аналитика), тогда как технические контроллеры и кэширование остаются во внешнем прикладном слое.

## Воспроизведение

Запуск только чистых юнит-тестов ядра без Spring из каталога `application_performance_management/vacancy-service`:

```bash
mvn -B test -Dtest=SalaryParserTest,VacancyAnalyticsCoreTest,DomainPurityTest
```

Полный прогон проверки (аудит импортов, юнит- и интеграционные тесты, живые вызовы всех комбинаций адаптеров) из корня репозитория:

```bash
python3 application_performance_management/hexagonal/verify_hexagonal.py
```
