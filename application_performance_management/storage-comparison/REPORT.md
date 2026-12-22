# Сравнение реляционной (PostgreSQL) и нереляционной (MongoDB) СУБД

На наборе из **10 000 вакансий** (80 компаний, 50 000 записей навыков) при одинаковом REST-интерфейсе и проиндексированных запросах **MongoDB 8.0 (Spring Data MongoDB)** превзошла **PostgreSQL 17 (Spring Data JPA)** по скорости записи в **2,0–3,0 раза** (**23 172** против **9 598 записей/с** на пакетах по 1 000 записей) и по пропускной способности чтения в **1,7–2,2 раза** (**16 910** против **10 046 req/s** по ключу и **1 880** против **867 req/s** по фильтру «навык + 7 дней»). В свою очередь **PostgreSQL** обеспечил атомарное обновление атрибута компании за **1 строку** (`p50 = 2,70 мс`) против **125 перезаписанных документов** в MongoDB (`p50 = 3,05 мс`) и гарантировал ссылочную целостность на уровне СУБД.

## 1. Ключевая сущность и профиль нагрузки

Ключевая сущность сервиса парсинга вакансий — **вакансия (`VacancyRecord`)**: идентификатор, URL, название, город, вилка зарплаты (`raw`, `minRub`, `maxRub`, `currency`), дата публикации (`publishedAt`), формат работы (`remoteAllowed`, `grade`), связанная **компания** (`name`, `industry`, `employeeRange`), список **навыков** (`skills`) и **гибкие атрибуты** конкретного источника (`extraAttributes`: уровень английского, релокация, бонусы и т.п.).

Типичный профиль работы сервиса:

- **Соотношение чтения и записи (~90% / 10%)**: пользователи и аналитические отчёты часто открывают карточки по ключу и фильтруют каталог по городу, навыку и окну дат («вакансии за последнюю неделю»); запись происходит порционно при фоновом парсинге (100–1 000 записей за проход) и изредка точечно при обновлении вакансии или карточки компании.
- **Связи с другими сущностями**: многие вакансии относятся к одной компании (`N:1`), а каждая вакансия содержит 3–8 навыков (`1:N` / `M:N`).
- **Транзакции и гибкость схемы**: при сохранении спарсенной вакансии нужна целостность одной карточки (компания + поля + навыки), а не сложные многотабличные финансовые транзакции; при этом набор дополнительных полей с разных площадок меняется со временем, что требует либо миграций схемы / `JSONB` в SQL, либо гибких документов в NoSQL.

## 2. Реализация в двух СУБД

Обе реализации размещены в одном приложении Spring Boot 3.5.9 / Java 21 ([storage-comparison](.)) за общим интерфейсом [VacancyStorageEngine.java](src/main/java/edu/study/apm/storage/port/VacancyStorageEngine.java) и одинаковыми HTTP-маршрутами `/api/storage/{postgres|mongo}/...` ([StorageController.java](src/main/java/edu/study/apm/storage/web/StorageController.java)):

### Реляционная модель — PostgreSQL 17 + Spring Data JPA ([postgres/](src/main/java/edu/study/apm/storage/postgres))

- **3 нормализованные таблицы** (3НФ): `companies` ([CompanyEntity.java](src/main/java/edu/study/apm/storage/postgres/CompanyEntity.java)), `pg_vacancies` и дочерняя таблица `pg_vacancy_skills` ([VacancyJpaEntity.java](src/main/java/edu/study/apm/storage/postgres/VacancyJpaEntity.java)).
- **Индексы**: PK `pg_vacancies(id)`, `companies(id)` + `UNIQUE(name)`, составной B-Tree `idx_pg_vacancies_city_published (city, published_at)`, `idx_pg_vacancies_published (published_at)`, `idx_pg_vacancies_company (company_id)`, а также `idx_pg_skills_vacancy (vacancy_id)` и `idx_pg_skills_skill (skill)`.
- **Оптимизации JPA**:
  - `VacancyJpaEntity` реализует `Persistable<String>`, чтобы при назначенном строковом ID `save()`/`saveAll()` выполнял чистый `INSERT` без предварительного `SELECT`;
  - `CompanyEntity` использует `SEQUENCE` (`allocationSize = 50`), а в [application.properties](src/main/resources/application.properties) включены `hibernate.jdbc.batch_size=100`, `order_inserts=true` и параметр драйвера PostgreSQL `reWriteBatchedInserts=true`;
  - запросы в [VacancyJpaRepository.java](src/main/java/edu/study/apm/storage/postgres/VacancyJpaRepository.java) используют `JOIN FETCH v.company LEFT JOIN FETCH v.skills` (исключает проблему N+1), а фильтр по навыку использует `EXISTS (SELECT 1 FROM v.skills s WHERE s = :skill)`, чтобы возвращать полный список навыков найденной вакансии.
  - Переменные атрибуты `extraAttributes` сериализуются в колонку `extra_attributes_json`.

### Нереляционная модель — MongoDB 8.0 + Spring Data MongoDB ([mongo/](src/main/java/edu/study/apm/storage/mongo))

- **1 коллекция документов** `vacancies` ([VacancyDocument.java](src/main/java/edu/study/apm/storage/mongo/VacancyDocument.java)): объекты `company`, `salary`, массив `skills` и карта `extraAttributes` встроены непосредственно в документ вакансии.
- **Индексы** (зеркало PostgreSQL, создаются автоматически при старте): `_id_`, составной `idx_mongo_city_published {city: 1, publishedAt: -1}`, мультиключевой (multikey) `idx_mongo_skills_published {skills: 1, publishedAt: -1}`, `idx_mongo_published {publishedAt: 1}` и `idx_mongo_company_name {'company.name': 1}`.
- Пакетная вставка выполняется через `mongoTemplate.insert(docs, VacancyDocument.class)` ([MongoVacancyStorage.java](src/main/java/edu/study/apm/storage/mongo/MongoVacancyStorage.java)), чтение — через [VacancyMongoRepository.java](src/main/java/edu/study/apm/storage/mongo/VacancyMongoRepository.java).

## 3. Методика замеров

Замеры выполнены 22 декабря 2026 года на локальном стенде (OpenJDK Temurin 21.0.13.1, Spring Boot 3.5.9, PostgreSQL 17.12 со стандартным WAL/`fsync=on`, MongoDB 8.0.4 с WiredTiger и журналированием, `wrk` 4.2.0). Скрипт [benchmark.py](benchmark.py) прогревал JIT (500 записей + чтения), очищал обе БД и выполнял идентичные серии HTTP-запросов (keep-alive) на одном и том же наборе данных:

1. **Одиночная вставка**: 200 последовательных `POST /vacancies`.
2. **Пакетная вставка**: 10 пакетов по 100 записей и 10 пакетов по 1 000 записей (итого ровно **10 000 вакансий** и **80 компаний** в обеих БД; в PostgreSQL после загрузки выполнялся `ANALYZE`).
3. **Чтение по ключу**: 300 последовательных запросов + конкурентная нагрузка `wrk -t4 -c16 -d8s --latency` с циклическим перебором 1 000 разных ID.
4. **Фильтрация списков за последние 7 дней** (`2026-12-16`..`2026-12-22`):
   - `city=Москва` — **112 записей** (60 последовательных запросов + `wrk`);
   - `skill=Redis` — **224 записи** (60 последовательных запросов + `wrk`, проверка `JOIN + EXISTS` против multikey-индекса).
5. **Обновление отрасли компании** (`PUT /companies/{name}/industry`): 20 последовательных обновлений (1 строка в `companies` против 125 встроенных документов в MongoDB).

## 4. Результаты замеров

### Операции записи (последовательные прогоны)

| Операция | СУБД | p50, мс | p95, мс | Среднее, мс | Пропускная способность, зап./с | Соотношение |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Вставка 1 записи (200 шт.) | PostgreSQL 17 | 4,77 | 6,81 | 5,00 | 200,2 | 1,0× |
| Вставка 1 записи (200 шт.) | MongoDB 8.0 | **1,63** | **2,05** | **1,68** | **597,1** | **2,98×** |
| Пакет 100 записей (×10) | PostgreSQL 17 | 17,61 | 21,04 | 18,17 | 5 505,0 | 1,0× |
| Пакет 100 записей (×10) | MongoDB 8.0 | **8,06** | **16,49** | **9,13** | **10 951,4** | **1,99×** |
| Пакет 1 000 записей (×10) | PostgreSQL 17 | 99,18 | 131,68 | 104,19 | 9 598,3 | 1,0× |
| Пакет 1 000 записей (×10) | MongoDB 8.0 | **44,80** | **54,12** | **43,16** | **23 171,6** | **2,41×** |

### Операции чтения и обновления компании (на 10 000 вакансий)

| Операция | СУБД | Посл. p50, мс | Посл. p95, мс | `wrk` req/s (16 соед.) | `wrk` p50 | `wrk` p99 | Ошибки |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Чтение по ключу (`GET /{id}`) | PostgreSQL 17 | 1,30 | 1,72 | 10 046,1 | 1,37 мс | 11,29 мс | 0 |
| Чтение по ключу (`GET /{id}`) | MongoDB 8.0 | **0,95** | **1,22** | **16 909,8** | **0,82 мс** | **3,27 мс** | 0 |
| Фильтр «Москва + 7 дней» (112 зап.) | PostgreSQL 17 | 7,26 | 13,04 | 1 512,8 | 9,73 мс | 27,24 мс | 0 |
| Фильтр «Москва + 7 дней» (112 зап.) | MongoDB 8.0 | **3,07** | **3,93** | **3 026,7** | **4,87 мс** | **11,76 мс** | 0 |
| Фильтр «Redis + 7 дней» (224 зап.) | PostgreSQL 17 | 8,39 | 9,62 | 866,9 | 17,08 мс | 35,49 мс | 0 |
| Фильтр «Redis + 7 дней» (224 зап.) | MongoDB 8.0 | **3,13** | **3,53** | **1 879,7** | **8,06 мс** | **16,49 мс** | 0 |
| Обновление компании (`PUT`, 20 раз) | PostgreSQL 17 | **2,70** | **3,37** | — (1 строка/вызов) | — | — | 0 |
| Обновление компании (`PUT`, 20 раз) | MongoDB 8.0 | 3,05 | 4,36 | — (125 док./вызов) | — | — | 0 |

![Сравнение PostgreSQL 17 и MongoDB 8.0 по записи, задержке чтения/обновления и пропускной способности wrk](evidence/postgres-vs-mongo.png)

Полные данные сохранены в [storage-metrics.json](evidence/storage-metrics.json), а сырые отчёты `wrk` — в [wrk-postgres-by-id.txt](evidence/wrk-postgres-by-id.txt), [wrk-mongo-by-id.txt](evidence/wrk-mongo-by-id.txt), [wrk-postgres-city-week.txt](evidence/wrk-postgres-city-week.txt), [wrk-mongo-city-week.txt](evidence/wrk-mongo-city-week.txt), [wrk-postgres-skill-week.txt](evidence/wrk-postgres-skill-week.txt) и [wrk-mongo-skill-week.txt](evidence/wrk-mongo-skill-week.txt).

## 5. Анализ планов запросов, сложности и узких мест

### Подтверждение работы индексов (`EXPLAIN`)

Обе СУБД использовали созданные индексы без полных сканирований основной таблицы/коллекции ([postgres-explain.txt](evidence/postgres-explain.txt), [mongo-explain.json](evidence/mongo-explain.json)):

- **Чтение по ключу**: PostgreSQL выполнил `Index Scan` по `pg_vacancies_pkey` + `Hash Join` с `companies` + `Nested Loop Left Join` по `idx_pg_skills_vacancy` (`0,180 мс` исполнения, **5 строк** на 1 вакансию, `shared hit=8`, планирование `1,164 мс`). MongoDB 8.0 применила ускоренный путь **`EXPRESS_IXSCAN`** по `_id_` (`totalKeysExamined = 1`, `totalDocsExamined = 1`, `executionTimeMillis = 0`).
- **Фильтр «Москва + 7 дней» (112 вакансий)**: PostgreSQL использовал `Bitmap Index Scan` по `idx_pg_vacancies_city_published`, затем выполнил 112 обращений к `idx_pg_skills_vacancy`, размножив результат до **560 строк** (`shared hit=478`, `Sort` + `Unique`, `1,921 мс` на сервере + дедупликация в Hibernate). MongoDB выполнила один `IXSCAN` по `idx_mongo_city_published` (`totalKeysExamined = 112`, `totalDocsExamined = 112`, `1 мс`) и сразу отдала 112 готовых документов.
- **Фильтр «Redis + 7 дней» (224 вакансии)**: PostgreSQL объединил два `Bitmap Index Scan` (`idx_pg_skills_skill` — 3 333 строки и `idx_pg_vacancies_published` — 784 строки), присоединил `companies` и 224 раза прочитал `idx_pg_skills_vacancy`, получив **1 120 строк** (`shared hit=1187`, `4,093 мс`). MongoDB прошла одним multikey `IXSCAN` по `idx_mongo_skills_published` (`totalKeysExamined = 224`, `totalDocsExamined = 224`, `1 мс`).

### Сложность модели данных и реализации

| Критерий | PostgreSQL + Spring Data JPA | MongoDB + Spring Data MongoDB |
| --- | --- | --- |
| Файлов / строк кода адаптера | **5 файлов / 540 строк** | **3 файла / 260 строк** (~220 без `explain`) |
| Таблиц / коллекций | 3 таблицы (`companies`, `pg_vacancies`, `pg_vacancy_skills`) | 1 коллекция (`vacancies`) |
| Связи и вложенность | `@ManyToOne` + `@ElementCollection` + `JOIN FETCH` + `EXISTS` | Встроенные `company`, `salary`, массив `skills`, карта `extraAttributes` |
| Настройка пакетной вставки | `Persistable<String>`, `SEQUENCE`, `batch_size`, `reWriteBatchedInserts`, предварительный поиск компаний | Один вызов `mongoTemplate.insert(docs, ...)` |
| Объём таблиц в PostgreSQL | `pg_vacancy_skills`: **8 888 КиБ** (в 2,1× больше `pg_vacancies` — **4 176 КиБ**), `companies`: 72 КиБ | Хранение без дочерней таблицы навыков и внешних ключей |

### Выявленные узкие места

1. **Размножение строк и усиление записи в нормализованной SQL-схеме**: 5 навыков на вакансию превращают пакет из 1 000 вакансий в **6 000+ вставок** (1 000 в `pg_vacancies` + 5 000 в `pg_vacancy_skills` + проверка `companies`) и обновление 5 B-Tree индексов с проверкой FK и синхронным WAL-коммитом. На чтении `LEFT JOIN FETCH v.skills` умножает число строк в 5 раз (112 → 560, 224 → 1 120), нагружая сеть, `Sort/Unique` в PostgreSQL и сборку графа сущностей в Hibernate.
2. **Усиление записи при обновлении денормализованных сущностей в MongoDB**: при изменении поля `company.industry` PostgreSQL обновляет **1 строку** (`O(1)`), а MongoDB вынуждена перезаписывать все **125 документов** компании (`O(N)`). При 10 000 вакансий у крупного работодателя `updateMany` станет заметным узким местом и без многодокументной транзакции на replica set допускает временную несогласованность между документами.
3. **Накладные расходы ORM и `SORT` в памяти**: в PostgreSQL существенную часть p50 при пакетном чтении заняла десериализация 560–1 120 строк результата в сущности Hibernate и парсинг `extra_attributes_json`; в MongoDB дополнительный этап `SORT` возник из-за вторичной сортировки `_id: 1` поверх индекса `{city: 1, publishedAt: -1}` (добавление `_id: 1` в составной индекс убрало бы и эту сортировку).

## 6. Вывод и архитектурные компромиссы

Для текущего сценария **сервиса-агрегатора и парсера вакансий** (преобладание чтений карточек и списков, пакетная загрузка спарсенных данных, разнородные поля внешних площадок, редкие изменения справочника компаний) **лучше подходит MongoDB**:

- в 2,0–3,0 раза быстрее при пакетном и одиночном сохранении спарсенных вакансий;
- в 1,7–2,2 раза выше пропускная способность при чтении карточек и фильтрации по городу, дате и навыкам;
- вдвое меньше кода доступа к данным и нет миграций схемы при добавлении новых атрибутов парсера.

**Принимаемые архитектурные компромиссы при выборе MongoDB:**

- *Согласованность vs скорость чтения*: принимаем денормализацию данных компании внутри вакансий (обновление через фоновый `updateMany` и eventual consistency между карточками) и отсутствие проверки внешних ключей на уровне СУБД.
- *Масштабируемость vs сложные транзакции*: получаем простое горизонтальное шардирование коллекции по `city`/хэшу `_id`, но отказываемся от дешёвых многотабличных `JOIN`-агрегаций и строгих кросс-сущностных инвариантов.

**Когда следует выбрать PostgreSQL:** если проект вырастет из парсера в полноценную ATS/HR-платформу (отклики кандидатов, этапы собеседований, биллинг работодателей, строгая целостность и частые правки профилей компаний). При этом узкое место таблицы `pg_vacancy_skills` в PostgreSQL можно существенно сгладить, перенеся `skills` и `extraAttributes` в массивы / `JSONB` с GIN-индексом и сохранив нормализованную таблицу `companies` и ACID-гарантии.

## Воспроизведение

Из каталога `application_performance_management/storage-comparison` соберите проект и проверьте модульные тесты:

```bash
mvn -B verify
```

Для запуска через Docker поднимите PostgreSQL 17 и MongoDB 8 и запустите сервис:

```bash
docker compose up -d
java -jar target/storage-comparison-1.0.0.jar
```

Автоматический прогон всех замеров (поднимает изолированные локальные PostgreSQL 17 и MongoDB 8, собирает `wrk` и планы `EXPLAIN`) и построение графика из корня репозитория:

```bash
python3 application_performance_management/storage-comparison/benchmark.py
uv run --with matplotlib python3 application_performance_management/storage-comparison/plot_storage.py
```
