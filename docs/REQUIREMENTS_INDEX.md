# Deployment System — Requirements Index

Актуализация: 03.12.2026. Область: спецификации ветки main, глоссарий, инженерные правила и Architecture Handover от 14.11.2026 (проектный контекст).
Статус: навигационный индекс, не новая спецификация и не утверждение новых бизнес-решений.

## Как пользоваться (предлагаемый рабочий протокол)

1. Перед обсуждением новой темы, изменением требований, созданием issue или спецификации открыть этот индекс, найти тему/синоним и прочитать указанные первичные разделы в актуальной ветке. Не отвечать по старому Handover или по индексу вместо источника.
2. Если вопрос уже согласован, сослаться на источник и не запрашивать повторное утверждение, если пользователь не просит пересмотреть решение. Если источники расходятся, показать обе формулировки; явно датированное согласованное изменение отличать от неподтверждённого предложения. Не выбирать правило только по дате файла.
3. Для OPEN обсуждать только нерешённую часть. Для CONFLICT установить, является ли расхождение устаревшей ссылкой или реально незакрытым решением. Не переносить неподтверждённое требование в новый DS.
4. После согласования изменения обновлять первичный раздел, ссылки потребителей и этот индекс одним согласованным изменением. Идентификаторы Q-* ниже стабильны, названия и якоря источников можно уточнять. В смежных DS ссылаться на существующий контракт вместо повторного определения.
5. Если индекс отсутствует, устарел или не охватывает тему, искать в актуальных DS, глоссарии, issues и при необходимости Handover. Индекс не подтверждает реализацию.

## Текущий план реализации и приёмки

[ACCEPTANCE_ROADMAP.md](ACCEPTANCE_ROADMAP.md) — согласованный порядок функциональной приёмки по экранам, статус этапов и точка продолжения. При возобновлении работы сначала проверить индекс, затем план и первичные требования для текущего этапа.

## Карта документов

03.12.2026: номера DS-002 и DS-005 обменены по решению владельца: DS-002 — Environment Management, DS-005 — Nexus Connections. Номера A-*, Q-* и GitHub Issues не менялись.

| Документ | Ответственность |
|---|---|
| [DS-001](specifications/DS-001_Foundation_Technical_Spec_RU.md) | Foundation, bootstrap, локальная разработка, PostgreSQL/Flyway, health API, UI, Docker, функциональная приёмка |
| [DS-002](specifications/DS-002_Environment_Management_RU.md) | Environment Management, A-01: левая и правая области, группы, DnD, inline-создание, lifecycle, хосты M:N и Add Server; детали UI и физическая модель открыты |
| [DS-003](specifications/DS-003_Artifact_Sources_Technical_Spec_RU.md) | ArtifactSource interface, Maven search/version/asset, checksum, SNAPSHOT resolution, проверки, контракт будущих модулей |
| DS-004 | Отдельного файла в main нет; Component Registry частично определён DS-003 и глоссарием |
| [DS-005](specifications/DS-005_Nexus_Connections_Technical_Spec_RU.md) | NexusConnection, NexusRepository, credentials, диагностика, HTTP/retry, lifecycle, API/UI |
| [DS-006 Overview](specifications/DS-006_Deployment_Planning_Overview_RU.md) | Планирование, декомпозиция, сквозные правила, READY Gate |
| [DS-006.1](specifications/DS-006.1_Basic_Planning_RU.md) | Входные данные, операции, targets, profiles, базовые проверки |
| [DS-006.2](specifications/DS-006.2_Dependencies_RU.md) | Граф зависимостей, внешние компоненты, порядок и исключения |
| [DS-006.3](specifications/DS-006.3_Plan_UI_RU.md) | Plan UI, DnD, предупреждения, подтверждения |
| [DS-006.4](specifications/DS-006.4_Smart_Redeployment_RU.md) | Последнее известное состояние, частичный redeploy, Force Redeploy, downgrade |
| [DS-006.5](specifications/DS-006.5_Execution_Lifecycle_RU.md) | Статусы, ручные решения, аудит, доказательство TESTING success |
| [DS-006.6](specifications/DS-006.6_Concurrency_Safety_RU.md) | Блокировки и конкурентные executions |
| [DS-007](specifications/DS-007_Deployment_Execution_Decisions_RU.md) | Component-based execution, Temporal, барьеры, таймауты, retry, recovery |
| [DOMAIN_MODEL_GLOSSARY](DOMAIN_MODEL_GLOSSARY.md) | Канонические имена, старые названия, согласованные/предлагаемые SQL-имена, открытые расхождения |
| [ENGINEERING_GUIDELINES](ENGINEERING_GUIDELINES.md) | Тесты, CI, зависимости, безопасность и протокол приёмки |
| Architecture Handover, 14.11.2026 | Исторический контекст, не замена актуальным DS; доступен как файл проекта ChatGPT, не найден среди docs в main |

## Индекс вопросов

Статусы: AGREED — правило явно согласовано; PARTIAL — правило есть, детали открыты; OPEN — решение не подтверждено. Статус относится к вопросу, не к реализации. Ссылки указывают на конкретный файл и именованный раздел; при расхождениях см. ниже.

| ID | Вопрос / ключевые слова | Первичный раздел | Связанные источники | Статус |
|---|---|---|---|---|
| Q-001 | Стек, структура backend/frontend, модули | [DS-001](specifications/DS-001_Foundation_Technical_Spec_RU.md) §1–2 | Engineering Guidelines | AGREED |
| Q-002 | Health API, System Status UI | [DS-001](specifications/DS-001_Foundation_Technical_Spec_RU.md) §3 | — | AGREED |
| Q-003 | БД, Flyway, system_info, Docker, два режима запуска | [DS-001](specifications/DS-001_Foundation_Technical_Spec_RU.md) §4–6 | README | AGREED |
| Q-004 | CI, unit/integration/E2E, DoD, security scanning, SBOM | [Engineering Guidelines](ENGINEERING_GUIDELINES.md) | DS-001 §5, §7–8, §10–11 | PARTIAL |
| Q-005 | Nexus connection, URL, SSRF, lifecycle | [DS-005](specifications/DS-005_Nexus_Connections_Technical_Spec_RU.md) §2–3 | DS-003 Scope | AGREED |
| Q-006 | NexusRepository registration, RELEASE/SNAPSHOT, archive/restore | [DS-005](specifications/DS-005_Nexus_Connections_Technical_Spec_RU.md) §3, §6–7 | DS-003 Scope | AGREED |
| Q-007 | Внешние интеграции, health, диагностика, concurrent checks | [DS-005](specifications/DS-005_Nexus_Connections_Technical_Spec_RU.md) §4 | DS-003 «Технические решения» | AGREED |
| Q-008 | HTTP client, timeout, retry/backoff, 429/502/503/504 | [DS-005 §4.1](specifications/DS-005_Nexus_Connections_Technical_Spec_RU.md#41-общий-nexus-http-client--retry-policy-ds-005-и-ds-003) | DS-003 «Технические решения» — использует тот же контракт | AGREED |
| Q-009 | Credentials, encryption, rotation, секреты | [DS-005](specifications/DS-005_Nexus_Connections_Technical_Spec_RU.md) §5 | DS-001 §5; DS-006.1 snapshots; Handover §6 | PARTIAL |
| Q-010 | Nexus REST, UI, dependency guards, аудит | [DS-005](specifications/DS-005_Nexus_Connections_Technical_Spec_RU.md) §7–9 | DS-003 «Оставшиеся задачи»; DS-002 §3.15 (переиспользование AuditService, реализация аудита Environments отложена) | PARTIAL |
| Q-011 | ArtifactSource interface vs entity/table, UUID, credentials | [DS-003](specifications/DS-003_Artifact_Sources_Technical_Spec_RU.md#scope) Scope | DS-005 §6; Glossary §2 | AGREED |
| Q-012 | Maven coordinates, groupId/artifactId, Component registration | [DS-003](specifications/DS-003_Artifact_Sources_Technical_Spec_RU.md) «Поиск и версии», «Регистрация компонента», «Контракт будущих модулей» | Glossary §3, §5–6; будущий DS-004 | AGREED для поведения, имя join table OPEN |
| Q-013 | Version dropdown, сортировка, пагинация, partial failure | [DS-003](specifications/DS-003_Artifact_Sources_Technical_Spec_RU.md) «Поиск и версии», «Технические решения», «Контракт будущих модулей» | DS-005 §4.1 | PARTIAL |
| Q-014 | SNAPSHOT logical version / timestamped build, момент resolution, Retry | [DS-003](specifications/DS-003_Artifact_Sources_Technical_Spec_RU.md) «Поиск и версии», «Проверки доступности и целостности» | DS-006.1/4 | AGREED |
| Q-015 | Artifact identity, checksum SHA-256/SHA-512, extension/classifier | [DS-003](specifications/DS-003_Artifact_Sources_Technical_Spec_RU.md) «Идентичность артефакта» | DS-006 Overview READY Gate; DS-006.4; Glossary §7 | AGREED; совместимость Nexus OPEN |
| Q-016 | Проверка Nexus перед READY, перед первым STOP, daily READY checks | [DS-003](specifications/DS-003_Artifact_Sources_Technical_Spec_RU.md) «Проверки доступности и целостности» | DS-006 Overview READY Gate; DS-006.1 | PARTIAL (scheduler/уведомления открыты) |
| Q-017 | Environment groups, DEV/UAT/PROD, SNAPSHOT restrictions | [DS-006 Overview](specifications/DS-006_Deployment_Planning_Overview_RU.md) READY Gate | DS-003 «Контракт будущих модулей»; [DS-002](specifications/DS-002_Environment_Management_RU.md) §1; Handover §3 (история) | AGREED для актуальных gate rules |
| Q-018 | ComponentEnvironmentConfig, InventoryHost, targets, ActionProfile | [Glossary](DOMAIN_MODEL_GLOSSARY.md) §3, §5–6 | DS-006.1; DS-004 и DS-002 | PARTIAL |
| Q-019 | Job definition, branch, parameter defaults/overrides, contract revisions | Handover §6 (историческое решение о defaults/overrides) | [Glossary](DOMAIN_MODEL_GLOSSARY.md) §3, §5; DS-006.1; будущая спецификация | PARTIAL |
| Q-020 | Release DRAFT/READY, immutable Manifest, archived/SUPERSEDED, snapshots | [DS-006 Overview](specifications/DS-006_Deployment_Planning_Overview_RU.md) READY Gate | DS-003 «Контракт будущих модулей»; DS-006.5; Handover §7 для ещё не перенесённых деталей | PARTIAL |
| Q-021 | READY Gate, TESTING success, Production Gate, CR | [DS-006 Overview](specifications/DS-006_Deployment_Planning_Overview_RU.md) READY Gate | DS-003 identity/checks; DS-006.5; ServiceNow OPEN | PARTIAL |
| Q-022 | DeploymentPlan, snapshot, profile/target/job validation, optional STOP/START/VALIDATE | [DS-006.1](specifications/DS-006.1_Basic_Planning_RU.md) «Правила» | DS-006 Overview; DS-003; DS-007 | PARTIAL |
| Q-023 | Dependency graph, reverse STOP, external dependencies, operator exclusion | [DS-006.2](specifications/DS-006.2_Dependencies_RU.md) «Утверждённое поведение» | DS-006.3; DS-007 | AGREED в рамках MVP |
| Q-024 | Plan UI, order, DnD, warnings, acknowledgement | [DS-006.3](specifications/DS-006.3_Plan_UI_RU.md) «Основной экран», «Перестановка», «Решения оператора» | DS-006.2/4 | PARTIAL |
| Q-025 | Smart redeploy, force, last known state, partial targets, downgrade | [DS-006.4](specifications/DS-006.4_Smart_Redeployment_RU.md) «Источник истины», «Построение повторного плана», «Downgrade и READY» | DS-003; DS-006.5 | PARTIAL |
| Q-026 | Execution statuses, SUCCEEDED, SKIPPED, MANUALLY_COMPLETED, audit | [DS-006.5](specifications/DS-006.5_Execution_Lifecycle_RU.md) «Статусы», «Ошибки и действия», «Immutable audit», «Связь с Release и READY Gate» | DS-007 execution mechanics | PARTIAL |
| Q-027 | Concurrency lock key, duration, external components, DRAFT edits | [DS-006.6](specifications/DS-006.6_Concurrency_Safety_RU.md) «Утверждённое правило», «Надёжность» | DS-006 Overview; DS-007; DS-002 §3.10 (ограничения изменений окружения) | PARTIAL |
| Q-028 | Phase-based vs Component-based, ALL_AT_ONCE, stage barriers | [DS-007](specifications/DS-007_Deployment_Execution_Decisions_RU.md) «Утверждённая модель исполнения» | DS-006.1/2/3/4 | AGREED |
| Q-029 | Timeout, external job correlation, retry, late response, recovery, operator | [DS-007](specifications/DS-007_Deployment_Execution_Decisions_RU.md) «Согласование с DS-006», «Уточнения» | DS-006.5/6; [issue #7](https://github.com/Dvdav/deployment-system/issues/7) (ссылка из DS-007, содержимое здесь не сверено) | PARTIAL |
| Q-030 | Domain naming, DeploymentProfile→ActionProfile, Server→InventoryHost, SQL | [Glossary](DOMAIN_MODEL_GLOSSARY.md) §1–7 | DS-005/003/006; Handover | PARTIAL |
| Q-031 | ServiceNow CR, approval binding, env/window/execution | [DS-006 Overview](specifications/DS-006_Deployment_Planning_Overview_RU.md) «Вопросы для детализации», READY Gate | Handover §3/7/9 | OPEN (CR не отменён) |
| Q-032 | Release.revision, active execution vs READY→DRAFT, final release status | [DS-006 Overview](specifications/DS-006_Deployment_Planning_Overview_RU.md) «Вопросы для детализации» | Handover §7/9; DS-006.6 | OPEN |
| Q-033 | Env import/export, labels, host membership, inventory topology | DS-002 §3.1/4; Handover §5 (исторический контекст) | [Glossary](DOMAIN_MODEL_GLOSSARY.md) §3, §5–6; DS-006.1; [DS-002](specifications/DS-002_Environment_Management_RU.md) §3.1/4 | PARTIAL; M:N, операции со связью и глобальная уникальность имени InventoryHost и независимая идентификация hostname/FQDN/IP без DNS lookup, неизменяемость имени InventoryHost (§3.5) согласованы, физическая модель environment / inventory_host / environment_inventory_host согласована в DS-002 §3.19, базовые типы и ограничения §3.20 и индексы §3.21 согласованы, дополнительные ограничения и остальное OPEN |
| Q-034 | REMOVE, rollback, rolling, parallel independent components | [DS-006 Overview](specifications/DS-006_Deployment_Planning_Overview_RU.md) «Сквозные утверждённые ограничения» | DS-007; Handover §8–11 | PARTIAL; не добавлять автоматически |

| Q-035 | Environments UI, левая колонка, три постоянно видимые группы, drag-and-drop, Add Environment, inline Enter, ACTIVE/ARCHIVED; правая область, список хостов, Add Server (inline-строка внизу, автофокус, Enter/Escape, без записи до сохранения), повторное добавление и удаление связи; корзина при наведении, подтверждение, блокирующие зависимости, inline-переименование окружения, глобальная уникальность имён ACTIVE/ARCHIVED Environment без учёта регистра и крайних пробелов, длина 1–15, допустимые символы и inline-ошибки валидации, запрет переименования в чужое архивное имя; восстановление архивного окружения при повторном добавлении с предупреждением и подтверждением в прежней группе; hostname/FQDN/IP, глобальная уникальность InventoryHost без учёта регистра, без лимита Environment в 15 символов, раздельные hostname/FQDN/IP без DNS lookup и объединения алиасов, запрет переименования InventoryHost, trim, максимум 253 символа, синтаксическая валидация hostname/FQDN/IPv4/IPv6 без проверки доступности, индикация ошибки, нормализация hostname/FQDN в нижний регистр, удаление завершающей точки FQDN, канонизация IPv6, только самостоятельный hostname/FQDN/IP без параметров подключения; общие правила незавершённого inline-редактирования (Escape, без автосохранения при клике вне поля, предупреждение при уходе, игнорирование повторного Enter); ошибки сохранения, блокировка поля и индикатор загрузки, сохранение ввода, явный повтор, проверка backend при неизвестном результате, без автоматического повтора; DnD с сохранением порядка, без подтверждения внутри группы, подтверждение смены группы с изменением правил deployment, запрет смены группы при активном deployment, восстановление позиции при отмене или подтверждённой ошибке; Show archived (скрыты по умолчанию, серые строки в прежних группах, read-only, без DnD, иконка восстановления и подтверждение); матрица изменений при активном deployment (включая WAITING_FOR_OPERATOR и backend guard), иконка замка, disabled-действия, tooltip с причиной, автоматическое обновление после завершения последнего deployment; порядок окружений (новые/восстановленные в конце активных, архивные после активных, переименование без перестановки, без сортировки по имени); сортировка хостов по имени без DnD, подсветка после добавления, прокрутка и подсветка существующей строки при повторном добавлении; Optimistic Locking, HTTP 409, обновление данных с сохранением ввода без автоматической перезаписи, включая порядок окружений и состав хостов; административный аудит через общий AuditService (требования согласованы, реализация вне A-01); поиск хостов по подстроке имени/IP без учёта регистра при вводе, очистка фильтра без изменений БД, сброс при переключении окружения и Add Server, отдельные пустые состояния No servers configured / No matching servers; автоматический выбор окружения при открытии, создании, восстановлении и архивировании выбранного, выделение строки, Select an environment и блокировка Add Server без выбора; Skeleton при начальной загрузке, индикатор справа при переключении, причина ошибки и Retry, изоляция данных выбранного окружения, независимость левой колонки при ошибке хостов; структура PostgreSQL из environment, inventory_host, environment_inventory_host (UUID PK, составной PK/FK связи); типы и обязательность полей, VARCHAR + CHECK для групп/статусов, неотрицательные sort_order/version, глобальная уникальность имён, ON DELETE RESTRICT; индексы UNIQUE lower(name), (environment_group, status, sort_order), UNIQUE inventory_host.name, обратный индекс inventory_host_id, без дублирования PK и индекса поиска по подстроке; единая environment.version (начальная 0, изменения окружения и связей с хостами, без увеличения при повторной связи/чтении, без версии InventoryHost), конкурентное изменение порядка (желаемый порядок, ожидаемые версии, совместимые блокировки состава групп, атомарность, HTTP 409, без таблицы версий групп); Transaction-level Advisory Locks для групп (ключи 1/2/3, единый порядок захвата, row locks и проверка версий в одной транзакции; не для долгоживущих deployment locks); timeout 3 сек/блокировка, 10 сек/транзакция, без автоматических повторов, подтверждённый rollback и HTTP 409 RESOURCE_BUSY, обновление данных с сохранением ввода (deadlock и реализация лимита OPEN); sort_order 0..N−1 для ACTIVE внутри каждой группы, добавление/восстановление в конец, пересчёт затронутых позиций, version только изменённых записей (порядок ARCHIVED OPEN) | [DS-002](specifications/DS-002_Environment_Management_RU.md) §1–3.26 | DS-001 §13; DS-005; DS-006.5/6; A-01 | AGREED для перечисленного поведения; остальной UI и детали OPEN |

## Известные расхождения / устаревшие ссылки (не новые решения)

| ID | Источники | Что проверить |
|---|---|---|
| C-001 | DS-006 Overview «Вопросы для детализации» / READY Gate vs DS-003 «Идентичность артефакта» и «Проверки доступности и целостности» (02.12) | Overview ещё называет checksum и точки проверок открытыми. DS-003 явно согласовал checksum и три точки проверки; реальная совместимость Nexus остаётся открытой. Уточнить ссылки Overview, не переоткрывать согласованное. |
| C-002 | DS-007 «Согласование с DS-006»/«Уточнения» (19.11) vs DS-006.5 и DS-006 Overview READY Gate (02.12) | DS-007 оставляет влияние MANUALLY_COMPLETED на итог/гейт открытым; DS-006.5/Overview определяют его как подтверждение конкретной операции, допустимое для SUCCEEDED при выполнении остальных условий. Синхронизировать ссылки; не смешивать с SKIPPED. |
| C-003 | Handover §4/7/8/9 vs DS-003, DS-006 Overview, DS-007 и Glossary | Устаревшие ArtifactSource entity, ручной groupId, фиксация SNAPSHOT на Manifest, READY-before-TESTING, старые имена и открытый выбор execution strategy. В актуальных DS есть новые явно согласованные правила. Не восстанавливать прежнюю модель из Handover. |
| C-004 | Handover §5 vs DS-006.4 | Старое правило «все targets» отличать от нового smart redeployment: все необходимые targets, без произвольного ручного выбора; точная актуальная семантика в DS-006.4. |
| C-005 | README «DS-001 версия 1.1» vs DS-001 header (1.2 от 29.11) | Метаданные README устарели; не использовать номер версии из README как приоритет. |
| C-006 | DS-007 vs DS-006.6 | DS-007 оставляет concurrency locks открытыми; DS-006.6 определяет granularity/duration; техническая реализация остаётся открытой. |

Не является исчерпывающим аудитом всех противоречий. Полнота DS-004 и DS-002, полная сверка GitHub issues, реализация и тесты не проверялись. Не закрывать вопросы по этому индексу без чтения источников.

## Обновление индекса

При изменении требования найти Q-ID, изменить ссылку/статус и при необходимости добавить новый Q-ID или запись C-ID. Не удалять старый ID без указателя на замену. По мере детализации DS-004 и DS-002 переносить ссылки на их реальные разделы, сохранив ссылки на общие контракты DS-005 и DS-003. Не дублировать содержание общего контракта в индексе. При расхождении файла и индекса первичный файл требуется перечитать.
