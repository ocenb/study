# Кэширование горячих данных: Caffeine и Redis

Подключение кэширования для сводной аналитики по 4 000 вакансий (`GET /api/vacancies/analytics`) снизило медианное время ответа с **94,01 до 1,96 мс** в Caffeine (ускорение в **48,1 раза**) и с **99,97 до 3,23 мс** в Redis (ускорение в **31,0 раза**). Под нагрузкой `wrk` пропускная способность выросла с **25,4 req/s** без кэша до **34 539,9 req/s** с Caffeine и **20 112,1 req/s** с Redis. При запуске двух экземпляров на разных портах подтверждено, что Caffeine хранит данные локально (второй инстанс делает свой запрос в БД и после `PUT` на первом инстансе отдаёт устаревшую запись), тогда как Redis разделяет кэш между обоими экземплярами и мгновенно синхронизирует инвалидацию через `@CacheEvict`.

## 1. Выбор горячих данных и конфигурация

В сервисе парсинга вакансий ([vacancy-service](../vacancy-service/)) чаще всего читаются и реже всего обновляются три вида данных:

1. **Сводная аналитика по рынку** (`GET /api/vacancies/analytics`, кэш `vacancyAnalytics`, ключ `'summary'`) — требует полной выборки таблицы `vacancies`, разбора строковых зарплат в рубли, расчёта медианы, средних по городам и рейтинга навыков.
2. **Карточка вакансии по ID** (`GET /api/vacancies/{id}`, кэш `vacancyById`, ключ `#id`) — точечное чтение при открытии вакансии из списка.
3. **Подборка вакансий по городу** (`GET /api/vacancies?city=...`, кэш `vacanciesByCity`, ключ `#city.toLowerCase()`) — регулярная фильтрация каталога.

Все три метода в [VacancyCatalogService.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/application/VacancyCatalogService.java) аннотированы `@Cacheable`, а операции записи `updateVacancy` (`PUT /api/vacancies/{id}`) и `saveOrUpdate` сбрасывают затронутые ключи через `@Caching(evict = { @CacheEvict(...) })`.

Переключение между вариантом A и вариантом B выполняется **одним параметром** `spring.cache.type` без правки бизнес-кода ([application.properties](../vacancy-service/src/main/resources/application.properties), [CacheConfig.java](../vacancy-service/src/main/java/edu/study/apm/vacancies/application/CacheConfig.java)):

- **Вариант A (`spring.cache.type=caffeine`)** — локальный кэш `CaffeineCacheManager`, `maximumSize=1000,expireAfterWrite=10m` (TTL 10 минут).
- **Вариант B (`spring.cache.type=redis`)** — распределённый кэш `RedisCacheManager`, `spring.cache.redis.time-to-live=10m`, префикс ключей `vacancy-service::`, JSON-сериализация значений. Конфигурация контейнера для Redis 7 приведена в [docker-compose.yml](../vacancy-service/docker-compose.yml).

## 2. Методика замеров

Замеры выполнены 6 декабря 2026 года на локальном стенде (OpenJDK Temurin 21.0.13.1, Spring Boot 3.5.9, Redis 8.12.1, `wrk` 4.2.0, `curl`, общая БД H2 по TCP на 4 000 вакансий). Скрипт [measure_cache.py](measure_cache.py) выполнял два этапа:

1. **Одиночный экземпляр (`none`, `caffeine`, `redis`)**: после прогрева JIT для каждого маршрута проведено по 5 пар замеров `curl -w '%{time_total}'` с полной очисткой кэша перед первым вызовом (промах → обращение к БД, проверка счётчика `dbReads`) и немедленным повторным вызовом (попадание → 0 обращений к БД). Затем прогретый маршрут нагружался `wrk -t4 -c16 -d8s --latency`.
2. **Два экземпляра (порты `18091` и `18092`)**: оба процесса подключались к одной базе `jdbc:h2:tcp://127.0.0.1:19092/mem:shared_*`. Сначала прогревался кэш запросом на инстанс 1, затем выполнялся первый запрос на инстанс 2. После этого `PUT /api/vacancies/1000150058` обновлял зарплату через инстанс 1 и проверялись ответы и счётчики БД на обоих экземплярах.

## 3. Результаты: один экземпляр

### Промах в кэш vs попадание (`curl`, медиана по 5 прогонам)

| Маршрут | Режим | 1-й вызов (промах), мс | Повторный вызов (попадание), мс | Ускорение |
| --- | --- | ---: | ---: | ---: |
| `GET /api/vacancies/analytics` | Без кэша (`none`) | 79,99 | 81,50 | 0,98× |
| `GET /api/vacancies/analytics` | Caffeine | 94,01 | 1,96 | **48,1×** |
| `GET /api/vacancies/analytics` | Redis | 99,97 | 3,23 | **31,0×** |
| `GET /api/vacancies/1000150058` | Без кэша (`none`) | 3,70 | 3,46 | 1,07× |
| `GET /api/vacancies/1000150058` | Caffeine | 4,07 | 1,70 | **2,4×** |
| `GET /api/vacancies/1000150058` | Redis | 5,43 | 2,62 | **2,1×** |
| `GET /api/vacancies?city=Москва` | Без кэша (`none`) | 16,24 | 16,68 | 0,97× |
| `GET /api/vacancies?city=Москва` | Caffeine | 17,32 | 3,59 | **4,8×** |
| `GET /api/vacancies?city=Москва` | Redis | 19,47 | 7,03 | **2,8×** |

### Пропускная способность и задержки (`wrk -t4 -c16 -d8s --latency`)

| Маршрут | Режим | Запросов/с | Среднее | p50 | p99 | Ошибки |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| `GET /api/vacancies/analytics` | Без кэша (`none`) | 25,4 | 605,78 мс | 641,92 мс | 895,26 мс | 0 |
| `GET /api/vacancies/analytics` | Caffeine | **34 539,9** | 0,65 мс | 0,36 мс | 4,43 мс | 0 |
| `GET /api/vacancies/analytics` | Redis | **20 112,1** | 0,85 мс | 0,67 мс | 3,44 мс | 0 |
| `GET /api/vacancies/1000150058` | Без кэша (`none`) | 10 232,2 | 5,83 мс | 1,30 мс | 184,47 мс | 0 |
| `GET /api/vacancies/1000150058` | Caffeine | **41 870,6** | 0,48 мс | 0,32 мс | 3,47 мс | 0 |
| `GET /api/vacancies/1000150058` | Redis | **26 423,2** | 0,61 мс | 0,57 мс | 1,53 мс | 0 |

Caffeine обгоняет Redis по пропускной способности на попаданиях примерно в **1,6–1,7 раза**, потому что хранит объекты непосредственно в куче JVM и не тратит время на сетевой обмен по TCP и JSON-десериализацию. Особенно заметна цена десериализации на большом списке `GET /api/vacancies?city=Москва` (~667 записей): **3,59 мс** в Caffeine против **7,03 мс** в Redis.

![Сравнение Caffeine и Redis: промах/попадание, wrk и два экземпляра](evidence/caching-comparison.png)

## 4. Два экземпляра и инвалидация (`@CacheEvict`)

### Разделение кэша между инстансами (`GET /api/vacancies/analytics`)

| Шаг | Caffeine (`18091` / `18092`) | Redis (`18091` / `18092`) |
| --- | --- | --- |
| 1-й запрос на Инстанс 1 | **143,57 мс**, БД Инстанса 1: `0 → 1` (промах) | **290,73 мс**, БД Инстанса 1: `0 → 1` (промах, запись в Redis с TTL 600 с) |
| 2-й запрос на Инстанс 1 | **2,82 мс**, БД Инстанса 1: `1` (попадание) | **4,34 мс**, БД Инстанса 1: `1` (попадание) |
| 1-й запрос на Инстанс 2 | **122,29 мс**, БД Инстанса 2: `0 → 1` (**промах**) | **4,66 мс**, БД Инстанса 2: **`0`** (**попадание из Redis**) |
| 2-й запрос на Инстанс 2 | **2,69 мс**, БД Инстанса 2: `1` (попадание) | **3,83 мс**, БД Инстанса 2: **`0`** (попадание из Redis) |

В Redis перед обновлением присутствовали ключи `vacancy-service::vacancyAnalytics::summary` и `vacancy-service::vacancyById::1000150058` с фактическим `TTL = 600 с` ([redis-keys.txt](evidence/redis-keys.txt)).

### Проверка инвалидации после `PUT /api/vacancies/1000150058` на Инстансе 1

| Проверка | Caffeine (`CaffeineCacheManager`) | Redis (`RedisCacheManager`) |
| --- | --- | --- |
| Исходная зарплата в кэше обоих инстансов | `от 260 000 до 340 000 ₽` (средняя по БД: `260 229 ₽`) | `от 260 000 до 340 000 ₽` (средняя по БД: `260 229 ₽`) |
| Новая зарплата через `PUT` на Инстанс 1 | `от 390 000 ₽` | `от 410 000 ₽` |
| Ключи в Redis сразу после `PUT` | неприменимо | `[]` (`EXISTS` = `0`) |
| `GET` карточки на Инстансе 1 после `PUT` | `от 390 000 ₽` (БД: `1 → 2`, свежие данные) | `от 410 000 ₽` (БД: `1 → 2`, свежие данные) |
| `GET` карточки на Инстансе 2 после `PUT` | **`от 260 000 до 340 000 ₽`** (БД: `1`, **устаревший кэш**) | **`от 410 000 ₽`** (БД: `0`, **свежие данные из Redis**) |
| `GET /analytics` на Инстансе 2 после `PUT` | средняя `260 229 ₽` (**устарела до истечения TTL**) | средняя `260 261 ₽` (**пересчитана по свежей БД**) |

Исходные JSON-замеры и полные отчёты `wrk` сохранены в [cache-metrics.json](evidence/cache-metrics.json), [wrk-none-analytics.txt](evidence/wrk-none-analytics.txt), [wrk-caffeine-analytics.txt](evidence/wrk-caffeine-analytics.txt), [wrk-redis-analytics.txt](evidence/wrk-redis-analytics.txt), [wrk-none-by-id.txt](evidence/wrk-none-by-id.txt), [wrk-caffeine-by-id.txt](evidence/wrk-caffeine-by-id.txt) и [wrk-redis-by-id.txt](evidence/wrk-redis-by-id.txt).

## 5. Аналитический вывод и предпосылки для оптимизации

- **Когда достаточно Caffeine**: одиночный экземпляр или справочники, для которых допустимо расхождение между репликами на время TTL. Локальный кэш даёт минимальную задержку (**0,32–0,36 мс** p50) и максимальный RPS без сетевых накладных расходов и без внешней зависимости.
- **Когда необходим Redis**: горизонтальное масштабирование (2 и более экземпляров). С Caffeine каждый новый инстанс дублирует тяжёлые запросы в БД (холодный старт после деплоя) и хранит несогласованное состояние после `PUT` на соседнем узле вплоть до истечения 10-минутного TTL. С Redis второй инстанс сразу обслуживает запросы из общего кэша с 0 обращениями к БД, а `@CacheEvict` мгновенно очищает общие ключи.
- **Оптимизации для промышленной эксплуатации**:
  1. **Дифференцированный TTL**: для тяжёлой сводной аналитики (`vacancyAnalytics`) 10 минут оправданы, а для локального L1-кэша или часто меняющихся карточек при отказе от Redis TTL стоит сократить до 30–60 секунд, чтобы ограничить окно устаревания.
  2. **Точечная инвалидация списка по городу**: сейчас обновление любой вакансии очищает `vacanciesByCity` целиком (`allEntries = true`); при большом числе городов выгоднее удалять только старый и новый ключ города, либо заменить кэширование полного списка на кэширование агрегатов/первых страниц.
  3. **Двухуровневое кэширование (L1 Caffeine + L2 Redis + Pub/Sub инвалидация)**: для самых горячих небольших ключей позволяет совместить скорость локальной памяти с согласованностью между экземплярами.

## Воспроизведение

Из каталога `application_performance_management/vacancy-service` соберите сервис и при необходимости поднимите Redis через Docker:

```bash
mvn -B verify
docker compose up -d redis
```

Запуск двух экземпляров с Caffeine (общая H2 по TCP):

```bash
java -jar target/vacancy-service-1.0.0.jar --server.port=8081 --spring.cache.type=caffeine \
  --vacancy.h2.tcp-server.enabled=true --vacancy.h2.tcp-server.port=9092 \
  --spring.datasource.url='jdbc:h2:tcp://127.0.0.1:9092/mem:shared;DB_CLOSE_DELAY=-1'

java -jar target/vacancy-service-1.0.0.jar --server.port=8082 --spring.cache.type=caffeine \
  --vacancy.seed.count=0 \
  --spring.datasource.url='jdbc:h2:tcp://127.0.0.1:9092/mem:shared;DB_CLOSE_DELAY=-1'
```

Для переключения на Redis замените только `--spring.cache.type=redis` в обеих командах. Полный прогон автоматических замеров и построение графика из корня репозитория:

```bash
python3 application_performance_management/caching/measure_cache.py
uv run --with matplotlib python3 application_performance_management/caching/plot_cache.py
```
