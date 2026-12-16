# Deployment System

Монорепозиторий проекта Deployment System.

## Full Docker

Для первого запуска нужны Docker Engine с BuildKit, Compose V2 и доступ к Docker Hub, Maven Central и npm. Для локальной разработки начните с 2 CPU и 4 ГБ памяти для Docker. Фактическое потребление показывает `docker stats`.

Из корня проекта создайте `.env` командой `cp -n .env.example .env` и задайте в нём уникальный `POSTGRES_PASSWORD`. Затем выполните:

```sh
docker compose up --build -d
docker compose up -d --wait
docker compose ps
curl -i http://127.0.0.1:8081/api/health/ready
```

Откройте страницу System Status по адресу `http://127.0.0.1:8081/`. Порт можно изменить через `FRONTEND_PORT`. У всех трёх сервисов ожидается состояние `healthy`. При ошибке смотрите `docker compose logs backend postgres frontend`. После неудачной миграции исправьте причину и повторите запуск с тем же томом.

### Переключение Full Docker и Hybrid

Оба режима используют том `${COMPOSE_PROJECT_NAME}_postgres-data` того же Compose-проекта. Сохраняйте имя проекта при переключении. Если старая база создавалась с другим именем проекта, найдите том командой `docker volume ls` и укажите его точное имя в `POSTGRES_VOLUME` в `.env`.

- **Full Docker → Hybrid.** Выполните `docker compose down`, затем запустите PostgreSQL, локальные backend и Vite по инструкции ниже.
- **Hybrid → Full Docker.** Остановите локальные backend и Vite. Выполните `docker compose -f compose.dev.yaml down`, затем `docker compose up --build -d --wait`.

Том должен обслуживать только один экземпляр PostgreSQL. **Опция `down -v` удаляет общие данные обоих режимов.** Чтобы проверить сохранность, сравните значение `system_info` и время установки V1 до и после переключения командами ниже.

Если frontend открывается, но показывает ошибку связи, сравните ответы `curl -i http://127.0.0.1:8081/api/health/ready` и `docker compose exec backend wget -qO- http://127.0.0.1:8080/api/health/ready`. Первый запрос проходит через Nginx, второй проверяет backend внутри контейнера. При занятом порте укажите свободный `FRONTEND_PORT` и пересоздайте frontend через `docker compose up -d frontend`. При ошибке загрузки образа проверьте доступ к реестру командой `docker buildx imagetools inspect` с полным именем образа из Dockerfile.

При проверке Full Docker на macOS arm64 команда `docker compose ps` показала три сервиса в состоянии `healthy`. Единственным опубликованным портом был тестовый порт frontend на loopback. [Страница System Status в Full Docker](docs/screenshots/full-docker-up.png)

### Проверка восстановления

После успешного запуска остановите БД командой `docker compose stop postgres`. На странице нажмите `Refresh status`: backend доступен, PostgreSQL показывает DOWN. Выполните `docker compose start postgres` и повторите проверку. При остановке самого backend страница остаётся доступной через Nginx. Для возврата сервисов в рабочее состояние выполните `docker compose up -d --wait`.

Для проверки настроек выполните `docker inspect --format '{{json .HostConfig.RestartPolicy}} {{json .HostConfig.LogConfig}}' "$(docker compose ps -q backend)"`. Сервисы допускают до трёх рестартов при аварийном завершении процесса. Сам статус unhealthy не перезапускает процесс. Логи ротируются по 10 МБ, до трёх файлов на контейнер.

Базовые образы закреплены по digest в Dockerfile и `compose.yaml`. Для обновления проверьте нужный тег через `docker buildx imagetools inspect IMAGE:TAG`, замените digest индекса и повторите сборку, проверку health API и переключение режимов.

## Локальная разработка

Для backend нужны JDK 21, Maven 3.6.3 или новее и запущенный Docker Engine/Desktop с Compose V2 или новее. Для frontend нужны Node.js 22 (от 22.12.0) и npm 10. Проверьте версии командами `mvn -v`, `docker version`, `docker compose version`, `node -v` и `npm -v`. Maven должен использовать JDK 21.

Из корня репозитория:

```sh
mvn -f backend/pom.xml clean verify
npm --prefix frontend ci
npm --prefix frontend run build
```

### PostgreSQL и запуск backend

Из корня репозитория создайте `.env` командой `cp -n .env.example .env` и задайте в нём уникальный локальный пароль `POSTGRES_PASSWORD`. Файл используется и Docker Compose, и shell, поэтому значения со специальными символами заключайте в одинарные кавычки. Проверьте, что Git игнорирует файл, командой `git check-ignore .env`.

```sh
docker compose -f compose.dev.yaml up -d --wait postgres
docker compose -f compose.dev.yaml ps
(
  set -a
  . ./.env
  set +a
  mvn -f backend/pom.xml spring-boot:run
)
```

PostgreSQL доступна только на `127.0.0.1`. Если порт 5432 занят, задайте свободный `POSTGRES_PORT` в `.env`. Backend использует тот же порт, имя БД и пользователя. При необходимости JDBC URL можно задать через `SPRING_DATASOURCE_URL` без учётных данных в URL. Spring Boot по умолчанию слушает порт 8080. Для frontend выполните в отдельном терминале `npm --prefix frontend run dev`. Страница System Status доступна на `http://localhost:5173/`, если порт Vite свободен.

На странице `/` статусы Backend API и PostgreSQL обновляются при открытии и по кнопке `Refresh status`. Vite проксирует запросы к `http://127.0.0.1:8080`. Для другого адреса задайте `BACKEND_URL` при запуске Vite. При недоступном backend или таймауте браузера (5 секунд) состояние PostgreSQL отображается как `UNKNOWN`.

Тесты интерфейса запускаются командой `npm --prefix frontend test`. Для них используются Vitest (MIT), React Testing Library (MIT) и jsdom (MIT). Эти зависимости используются при разработке и обработке тестового DOM.

### Проверка health API

После запуска backend с PostgreSQL выполните:

```sh
curl -i http://localhost:8080/api/health/live
curl -i http://localhost:8080/api/health/ready
curl -i http://localhost:8080/api/health/unknown
```

Liveness возвращает `200 {"status":"UP"}` независимо от БД. Readiness выполняет
`SELECT 1` и возвращает `200 {"status":"UP","database":"UP"}` при доступной БД.
Неизвестный API-маршрут возвращает JSON с HTTP 404. При остановке PostgreSQL
после запуска backend readiness возвращает `503 {"status":"DOWN","database":"DOWN"}`.
После восстановления PostgreSQL повторите запрос, чтобы проверить возврат к HTTP 200.
Если PostgreSQL недоступна при запуске backend, Flyway может прервать запуск
приложения до того, как оно начнёт принимать HTTP-запросы.

Таймаут readiness по умолчанию составляет 2 секунды и задаётся переменной
`READINESS_TIMEOUT` (например, `1500ms`). Он охватывает ожидание соединения в
пуле и SQL-запрос. После истечения таймаута backend отвечает 503 и прерывает
задачу проверки. Если JDBC ещё ждёт сетевого ввода, поток может освободиться
позже. У PostgreSQL JDBC отдельно настроены 2 секунды на подключение и 5 секунд
на чтение из сокета. Одновременно выполняется до четырёх проверок, при
занятых потоках readiness сразу возвращает 503.

### Проверка миграции

После запуска backend проверьте схему и историю. На чистой базе для версии `1` должна появиться одна успешная запись. После повторного запуска backend запись должна остаться той же.

```sh
docker compose -f compose.dev.yaml exec -T postgres sh -c '
  psql -X -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" \
    -c "\\d system_info" \
    -c "SELECT installed_rank, version, description, success, installed_on FROM flyway_schema_history ORDER BY installed_rank"
'
```

`mvn -f backend/pom.xml clean verify` запускает интеграционные тесты на PostgreSQL 17.12 через Testcontainers. Тесты проверяют применение V1, запись и чтение через Spring JDBC, повторный запуск приложения и отказ запуска при ошибочной миграции. Проверено на Docker Desktop 4.100.1, Docker Engine 29.9.3 и Compose 5.7.1 на macOS arm64. Для скачивания образов PostgreSQL и Ryuk нужен доступ к Docker Hub. Если Testcontainers не находит Docker, проверьте доступ к Docker Engine и адрес сокета командой `docker context inspect`.

### Остановка и сброс локальной БД

Остановите backend и выполните `docker compose -f compose.dev.yaml down`. Команда сохраняет именованный volume. Следующий `up -d --wait postgres` использует тот же volume.

Для проверки на чистой локальной БД откройте `psql` командой ниже и выполните `INSERT INTO system_info (id, value) VALUES (1, 'persistence-check');`. После `down`, повторного `up` и запуска backend запрос `SELECT value FROM system_info WHERE id = 1;` должен вернуть `persistence-check`, а история Flyway должна сохранить исходную запись версии 1.

```sh
docker compose -f compose.dev.yaml exec postgres sh -c '
  exec psql -X -U "$POSTGRES_USER" -d "$POSTGRES_DB"
'
```

Если изменился пароль, смените его в существующей БД через интерактивную команду `\password` в `psql` и обновите `.env`. Изменение одного лишь `.env` действует при первой инициализации volume. При сбоях запуска проверьте `docker compose -f compose.dev.yaml ps` и `docker compose -f compose.dev.yaml logs postgres`, затем сверьте порт, имя базы и пользователя с `.env`.

Чтобы намеренно удалить все данные **локальной** базы, выполните `docker compose -f compose.dev.yaml down -v`. При следующем запуске PostgreSQL создаст пустую базу, а Flyway снова применит миграции.

### Структура репозитория

- `backend/` — Spring Boot приложение с базовым Java-пакетом `io.github.dvdav.deploymentsystem`.
- `frontend/` — приложение React, TypeScript, Vite и Material UI. Стартовый экран находится в `src/app/`.
- `docker/` — Dockerfile backend и frontend, конфигурация Nginx.
- `docs/` — спецификации проекта.

## Спецификации

- [DS-001 — Foundation & Local Development Environment](docs/specifications/DS-001_Foundation_Technical_Spec_RU.md) — согласованное техническое задание, версия 1.1.
- [DS-005 — Ansible Connections & Job Templates](docs/specifications/DS-005_Ansible_Connections_Requirements_RU.md) — запланированный этап, требования уточняются.
- [DS-008 — Deployment Planning: обзор и 6 частей](docs/specifications/DS-008_Deployment_Planning_Overview_RU.md) — архитектурные решения и декомпозиция для будущей реализации.

### Сквозной тест Foundation

С установленными Node.js 22, npm 10 и работающим Docker выполните:

```sh
cd frontend
npm ci
npx playwright install chromium
npm run test:e2e
```

Playwright (Apache-2.0) используется для тестов в Chromium. На Linux зависимости браузера можно установить через `npx playwright install --with-deps chromium`. Тест создаёт отдельный Compose-проект со случайным портом и собственным томом. Он открывает страницу, обновляет статусы, останавливает и восстанавливает PostgreSQL, затем останавливает backend. После проверки удаляются контейнеры, локальные образы и том этого тестового проекта. При сбое скриншот и trace сохраняются в `frontend/test-results/`.

### Environments (DS-002)

Экран доступен по пути `/environments` и через ссылку Environments в шапке. Add Environment открывает строку ввода в Development. Enter сохраняет, Escape отменяет. Двойной клик по имени включает переименование. Перетащите строку в другую группу для переноса. Add Server привязывает хост к выбранному окружению. Show archived позволяет просматривать и восстанавливать архивные окружения.

Проверка с JDK 21, Node.js 22 и Docker Desktop:

```sh
mvn -f backend/pom.xml clean verify
cd frontend
npm run build
npm test
npm run test:e2e -- --workers=1
```

Playwright создаёт отдельные Docker Compose проекты и временные базы, проверяет сохранение после reload, перенос между группами, работу с хостами, архивирование, восстановление, конфликт версий и потерю ответа после записи. Снимок рабочего экрана сохраняется в каталоге результата теста Environments под `frontend/test-results`.

Клиент передаёт версию десятичной строкой и присваивает каждой записи UUID в заголовке `X-Operation-Id`. Миграция V3 добавляет техническую таблицу результатов операций. Запись результата и изменение данных фиксируются одной транзакцией. При потере ответа клиент вызывает `POST /api/environments/operations/{id}/resolve`. Если запрос ещё в пути, проверка может первой занять идентификатор и предотвратить запоздалое изменение. Если проверка временно недоступна, кнопка Check result повторяет только проверку. Результаты сохраняются без автоматической очистки.

Проверка ограничений по активному deployment и зависимым компонентам относится к интеграции с соответствующими модулями. Административный аудит отложен по DS-002 §4.2.

## Nexus connections

Open **Nexus connections** to register Nexus 3 connections and repositories, replace a User Token, or run a check from a status indicator. See [DS-003 setup and verification](docs/NEXUS_CONNECTIONS.md) for key configuration, Docker and Hybrid startup, CLI rotation and the acceptance checklist.

## Jenkins connections

Open **Jenkins connections** to register pipelines, check Jenkins and synchronize declared job parameters. See [DS-004 setup and verification](docs/JENKINS_CONNECTIONS.md) for permissions, key configuration, Docker and Hybrid startup, and acceptance on a real Jenkins controller.
