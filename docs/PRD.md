# Deployment System — Product Requirements Document (PRD)

**Версия:** 0.1 · **Дата:** 15.12.2026 · **Статус:** DRAFT / требует ревью владельца.

Это рабочая консолидация требований, не новая утверждённая спецификация и не подтверждение реализации. Детальные правила остаются в соответствующих DS. При расхождениях следовать [Requirements Index](REQUIREMENTS_INDEX.md), показывать источники и отдельно согласовывать неразрешённые вопросы. Исторический Architecture Handover от 14.11.2026 используется только в непротиворечащей части.

## 1. Видение и проблема

Внутренняя корпоративная Release Management Platform для подготовки, контроля и воспроизводимого развёртывания многокомпонентных релизов. Оператору нужен единый интерфейс для выбора точных артефактов, настройки окружений, планирования зависимостей, запуска существующих Jenkins/Ansible jobs, наблюдения за ходом deployment и принятия решений при сбоях. Система не заменяет Nexus, Jenkins, Ansible или внешнюю систему управления Change Requests и не выполняет их функции заново.

Цель MVP — реальный сквозной deployment с Nexus и внешними job runners как минимум в DEVELOPMENT и TESTING, а не только демонстрация на mock-адаптерах. Реальный PRODUCTION требует согласованных контрольных механизмов; обход обязательных гейтов не допускается.

## 2. Пользователи и результат

- Release manager / оператор: формирует состав, выбирает окружение, проверяет план, запускает и контролирует deployment, разрешает ошибки.
- Администратор конфигурации: регистрирует окружения, хосты, интеграции, компоненты, зависимости и профили операций.
- Владелец продукта: принимает функциональность по согласованным сценариям.
- Аудитор / поддержка: восстанавливает фактическую историю, параметры без секретов и причины решений.

Это функциональные роли, не утверждённая RBAC-матрица. Целевой результат: меньше ручных согласований технических параметров, воспроизводимость состава и плана, предотвращение недопустимых запусков, прозрачное восстановление после сбоя. Численные KPI, baseline и целевые SLA не согласованы.

## 3. Функциональные требования

Идентификаторы PRD-* вводятся для трассировки, не заменяют DS/Q-ID и номера issues. Статус требований не означает Accepted. Термины, специфичные для внешней системы или формата, указываются с контекстом: Nexus Asset, Jenkins Pipeline, Ansible Job Template, Maven coordinates и т. п. Общие термины используются для действительно общих контрактов, без привязки к одному провайдеру.

| ID | Требование верхнего уровня | Источник / статус |
|---|---|---|
| PRD-01 | Рабочий backend, PostgreSQL, UI System Status, воспроизводимый Hybrid Development и Full Docker; фактические liveness/readiness без фиктивных статусов | [DS-001](specifications/DS-001_Foundation_Technical_Spec_RU.md), согласовано |
| PRD-02 | Управление Environment и InventoryHost; ровно одна группа DEVELOPMENT/TESTING/PRODUCTION, глобально переиспользуемые хосты, M:N, архивирование/восстановление, безопасное изменение порядка и состава, optimistic locking и ясные ошибки | [DS-002](specifications/DS-002_Environment_Management_RU.md), согласовано для этапа |
| PRD-03 | Регистрация NexusConnection и NexusRepository с RELEASE/SNAPSHOT, безопасными credentials, проверкой доступности, независимой диагностикой, lifecycle и guard зависимостей; не раскрывать credentials | [DS-003](specifications/DS-003_Nexus_Connections_Technical_Spec_RU.md), согласовано |
| PRD-04 | Jenkins: регистрация подключения с первым валидным Jenkins Job, обычный Jenkins Pipeline и Jenkins Multibranch Pipeline, идентификация по пути, проверка и синхронизация параметров, ревизии контракта для конкретной Jenkins Branch, сохранение UUID и истории; не запускать Jenkins Jobs из каталога | [DS-004](specifications/DS-004_Jenkins_Connections_Requirements_RU.md), согласовано |
| PRD-05 | Ansible: отдельное управление подключениями, Username + Password, Ansible Job Template ID, отображаемое имя из Ansible, Ansible Job Template / Ansible Workflow Job Template, Ansible Survey и Ansible Extra Variables, опциональный Ansible SCM Branch Override | [DS-005](specifications/DS-005_Ansible_Connections_Requirements_RU.md), PARTIAL; перенос остальных правил не утверждён |
| PRD-06 | Component Registry: регистрация компонентов с проверенными Maven координатами и форматом, источниками и зависимостями; циклы и self-dependencies запрещены; версия не хранится в Component | DS-006 пока отсутствует, [DS-007](specifications/DS-007_Artifact_Sources_Technical_Spec_RU.md), [Glossary](DOMAIN_MODEL_GLOSSARY.md), Handover; PARTIAL |
| PRD-07 | Поиск Maven артефактов, версий и точных Nexus Assets через активные привязанные NexusRepository, различать частичный отказ и отсутствие результата; без локального каталога/кэша версий | [DS-007](specifications/DS-007_Artifact_Sources_Technical_Spec_RU.md), согласовано с проверкой совместимости Nexus |
| PRD-08 | Конфигурация размещения компонентов по окружениям и хостам, ActionProfile для Component + Environment + Operation, явно выбранный Jenkins Job или Ansible Job и соответствующая ветка при наличии, ActionProfile overrides или значения по умолчанию из контракта внешнего job, проверка контрактов и параметров внешних jobs | [Glossary](DOMAIN_MODEL_GLOSSARY.md), DS-004/005, [DS-008.1](specifications/DS-008.1_Basic_Planning_RU.md), Handover §6; PARTIAL |
| PRD-09 | Release как редактируемый DRAFT, выбор версий из Nexus, неизменяемый ACTIVE ReleaseManifest при READY, история предыдущих ReleaseManifests; возможность создать новый DRAFT из существующего Release без наследования согласований Change Requests и успешных deployment в группе TESTING | [DS-008 Overview](specifications/DS-008_Deployment_Planning_Overview_RU.md), Handover §7; PARTIAL |
| PRD-10 | DeploymentPlan с точными Nexus Assets, целевыми InventoryHosts, параметрами внешних jobs, порядком, предупреждениями и блокирующими ошибками; preview, подтверждение и immutable snapshot | [DS-008.1](specifications/DS-008.1_Basic_Planning_RU.md), [DS-008.2](specifications/DS-008.2_Dependencies_RU.md), [DS-008.3](specifications/DS-008.3_Plan_UI_RU.md); PARTIAL |
| PRD-11 | Smart Redeployment по последнему известному состоянию DS, включая обновление только необходимых целевых InventoryHosts, Force Redeploy и предупреждение о downgrade; не выдавать историю за реальный runtime inventory | [DS-008.4](specifications/DS-008.4_Smart_Redeployment_RU.md), PARTIAL |
| PRD-12 | Durable execution через Temporal с реальными Jenkins/Ansible jobs, server-level результатами, таймаутами, операторскими решениями, повторным подключением и аудитом | [DS-009](specifications/DS-009_Deployment_Execution_Decisions_RU.md), [DS-008.5](specifications/DS-008.5_Execution_Lifecycle_RU.md); архитектура согласована, технические детали открыты |
| PRD-13 | Безопасная конкуренция: блокировки Component + Environment, включая затронутые внешние компоненты, до разрешения неопределённости исполнения; независимые executions без пересечения ключей допустимы | [DS-008.6](specifications/DS-008.6_Concurrency_Safety_RU.md), механизм реализации OPEN |
| PRD-14 | Production governance: только READY с ACTIVE ReleaseManifest, отдельные проверки deployment и CR; внешняя система управления Change Requests остаётся источником approvals; DS проверяет CR через общий контракт интеграции (PRD-16) | DS-008 Overview, Handover §3, Q-031; PARTIAL |
| PRD-15 | История Release, ReleaseManifest, DeploymentPlan, DeploymentExecution, DeploymentStep, попыток выполнения DeploymentStep и OperatorDecision без секретов; административный аудит по отдельному этапу | DS-008.5, DS-002/003, Handover; PARTIAL |
| PRD-16 | Реестр подключений к внешним REST-системам управления Change Requests по аналогии с Nexus/Jenkins/Ansible; независимый от поставщика интерфейс для создания CR на основании переданных данных и проверки существующих CR/approvals. Конкретную корпоративную реализацию интерфейса предоставляет владелец продукта вне данного проекта | Решение владельца 15.12.2026; граница согласована, детали OPEN |

## 4. Ключевые бизнес-правила

### 4.1 Release lifecycle и environment gates

| Статус | DEVELOPMENT | TESTING | PRODUCTION |
|---|---|---|---|
| DRAFT | RELEASE / SNAPSHOT | Только RELEASE | Запрещён |
| READY | Согласно активному ReleaseManifest | Только RELEASE | Только ACTIVE ReleaseManifest и обязательные проверки |

Все правила допуска deployment и обязательные проверки определяются исключительно значением `Environment.group` (`DEVELOPMENT`, `TESTING`, `PRODUCTION`), независимо от имени окружения. Имя окружения не используется для определения группы или выбора гейтов. Любое окружение группы PRODUCTION, независимо от его имени, проходит полный набор обязательных Production Gates. Обязательной последовательности прохождения окружений нет. Если в составе есть SNAPSHOT, TESTING и PRODUCTION запрещены. Переход DRAFT → READY требует успешного TESTING deployment текущего полного состава RELEASE-артефактов данного Release, подтверждения идентичности и актуальной проверки в Nexus; перевод выполняет оператор. Факт установки не равен прохождению функциональных тестов. Для DRAFT сохраняется immutable DeploymentExecution snapshot, без предварительного ReleaseManifest. READY замораживает состав. Изменение состава требует возврата в DRAFT и новой проверки доказательства для текущего состава; исторические ReleaseManifests и DeploymentExecutions не переписываются. Повторный TESTING gate для каждого production deployment того же READY не нужен. Проверка CR во внешней системе управления Change Requests остаётся обязательной для PRODUCTION; точная привязка и момент повторной проверки OPEN.

### 4.2 Идентичность артефакта

Сохранять Nexus Repository, Maven groupId/artifactId/version, Maven extension/classifier, точный Nexus Asset и его checksum (контрольную сумму файла). DS-007 требует SHA-256 (предпочтительно) или SHA-512; MD5/SHA-1 недостаточны. Доступность поддерживаемого Nexus Asset checksum на целевом Nexus требует реальной проверки. При подготовке каждого нового DeploymentExecution для выбранной Maven SNAPSHOT-версии система определяет актуальную опубликованную сборку в Nexus и фиксирует конкретный Nexus Asset, идентификатор сборки и контрольную сумму в неизменяемом снимке DeploymentExecution. Все операции данного DeploymentExecution, включая Retry на любом целевом InventoryHost, используют именно этот зафиксированный Nexus Asset, даже если после начала deployment в Nexus опубликована более новая сборка той же Maven SNAPSHOT-версии. При создании следующего DeploymentExecution актуальная сборка определяется заново. Проверять доступность и идентичность перед READY и перед первым действием deployment. Ежедневная проверка ACTIVE ReleaseManifests READY-релизов согласована, детали scheduler и уведомлений открыты. Не подменять отсутствующий Nexus Asset автоматически.

### 4.3 Планирование и исполнение

Lazy Configuration: не требовать настройки всех окружений при регистрации компонента; блокировать конкретный deployment при отсутствии необходимой конфигурации. DeploymentPlan учитывает зависимости компонентов, размещение по InventoryHosts, контракты Jenkins/Ansible Jobs, эффективные параметры этих jobs и точные Nexus Assets. Не останавливать внешние компоненты молча; изменения плана с учётом зависимостей и предупреждений — по DS-008.2/3. Версии не редактируются внутри плана.

Component-based: компоненты последовательно в допустимом порядке. Внутри компонента каждая включённая операция выполняется ALL_AT_ONCE по требуемым хостам с барьером результатов всех server-level шагов. STOP → DEPLOY → START → VALIDATE (STOP/START/VALIDATE конфигурируемы; VALIDATE после операции, приводящей сервис в рабочее состояние). При ошибке не начинать новые стадии, дождаться уже запущенных Jenkins/Ansible Jobs до таймаута, предоставить оператору контекст.

Retry только для необходимых целевых InventoryHosts с ошибкой или таймаутом после сверки прежнего запуска; не дублировать выполняющиеся Jenkins/Ansible Jobs, учитывать подтверждённый поздний успех, не позволять устаревшим ответам переписать новую попытку. Skip/Continue требует подтверждения и причины, Mark as Completed — подтверждения фактического результата конкретной операции и аудита, Abort не инициирует автоматический rollback или START. SUCCEEDED допускает необходимые шаги SUCCEEDED/MANUALLY_COMPLETED по DS-008.5; SKIPPED/UNKNOWN не дают SUCCEEDED. Неопределённость требует паузы/эскалации. COMPLETED_WITH_WARNINGS не засчитывается для READY. CANCELLED до первого шага; ABORTED после начала; FAILED — техническая невозможность завершения (детали открыты).

## 5. Нефункциональные требования и ограничения

- Security-first: минимальные поддерживаемые зависимости, pinned versions, SBOM, dependency/container scanning, license validation в CI/CD согласно [Engineering Guidelines](ENGINEERING_GUIDELINES.md). Не дублировать корпоративные security scanners.
- Секреты: encrypted credentials и защищённое управление ключами согласно DS-003, защищённые соединения, allowlist/TLS, отсутствие секретов в UI/API responses, логах, snapshots и Temporal history.
- Воспроизводимость: immutable snapshots DeploymentPlan/DeploymentExecution, идентичность Nexus Assets, история ревизий контрактов внешних jobs и идентификаторы внешних Jenkins/Ansible Jobs; не менять прошлые факты при редактировании Registry.
- Надёжность: детерминированные Temporal workflows, внешние обращения через Activities, correlation/idempotency, восстановление после рестартов, недопущение слепого повтора внешнего действия.
- UX: единообразные master-detail экраны, ясные loading/empty/error states, подтверждения опасных изменений, защита несохранённых данных и неизвестного результата, видимые конфликты; конкретные правила из DS-002/003/004.
- Стек: Java 21, Spring Boot modular monolith, PostgreSQL/Spring JDBC/Flyway, React/TypeScript/Vite/MUI, Docker/Compose, Temporal для исполнения. Детали и утверждённые версии — DS-001/Engineering Guidelines; корпоративная эксплуатационная готовность и SLA требуют отдельного подтверждения.

## 6. Сквозные критерии приёмки MVP (проект, для согласования)

| ID | Проверяемый результат |
|---|---|
| AC-01 | Реальные окружения/хосты и настройки сохраняются в PostgreSQL, после reload не теряются; конфликты изменений не приводят к тихой перезаписи |
| AC-02 | Реальные Nexus и Jenkins проверены по соответствующим DS; Ansible проверяется по будущей согласованной спецификации, секреты не раскрываются |
| AC-03 | Выбран конкретный Nexus Asset для Maven RELEASE или SNAPSHOT, корректно определены формат и контрольная сумма Nexus Asset; недоступность и отсутствие различаются |
| AC-04 | DRAFT с RELEASE успешно развёрнут в TESTING; при совпадении состава и проверки Nexus оператор может перевести его в READY. DRAFT в группе PRODUCTION и SNAPSHOT в группах TESTING/PRODUCTION блокируются независимо от имени окружения |
| AC-05 | Изменение артефакта/состава не наследует доказательство TESTING другого состава; исторический DeploymentExecution не изменяется |
| AC-06 | DeploymentPlan отражает все нужные целевые InventoryHosts и операции, зависимости, ошибки, предупреждения, ручные решения; циклы отклоняются |
| AC-07 | На трёх хостах одного компонента следующая стадия не начинается до барьера предыдущей; при сбое отображается контекст всех Jenkins/Ansible Jobs; retry не дублирует подтверждённый запуск |
| AC-08 | Перезапуск Temporal Worker не теряет ход исполнения и блокировки; пересекающиеся DeploymentExecutions не выполняются одновременно, непересекающиеся допускаются |
| AC-09 | Skip не превращается в успех; ручное завершение фиксирует конкретный подтверждённый результат, причину и автора; история доступна без секретов |
| AC-10 | Реальный сквозной сценарий в группах DEVELOPMENT и TESTING, воспроизводимые автоматические тесты, обязательные проверки безопасности, демонстрация и явная приёмка владельцем |

Критерии не являются отметками прохождения. Детальные сценарии и порядок — [Acceptance Roadmap](ACCEPTANCE_ROADMAP.md) и первичные DS. Production acceptance требует отдельной проверки интеграции с внешней системой управления Change Requests и security review; не заявлять готовность PRODUCTION только по результатам DEVELOPMENT/TESTING.

## 7. Scope / Non-goals

В MVP не вводить автоматический Nexus promotion, обязательный конвейер окружений, собственный approval engine, отдельные infrastructure zones, пользовательские множественные labels, несколько instances одного Component на одном хосте/окружении, глобальную иерархию параметров, автоматический выбор внешнего Jenkins/Ansible Job или Controller, автоматический rollback, HA-aware rolling и параллельность независимых компонентов внутри одного Execution. REMOVE, Jira, полноценный RBAC и административный аудит — отдельные решения/этапы; сроки и объём не утверждать автоматически. Отдельная сущность ArtifactSource persistence не нужна: NexusRepository реализует интерфейс. Не создавать таблицы будущих модулей преждевременно.

В scope DS входят регистрация подключений к внешним REST-системам управления Change Requests и общий контракт интеграции, позволяющий передавать данные для создания CR и проверять существующие CR/approvals. Вне scope DS остаются реализация адаптера конкретной корпоративной системы (её предоставляет владелец продукта), внутренние механизмы создания и согласования заявок во внешней системе. DS не является источником approvals. Без достоверной проверки обязательных условий Production Governance реальный PRODUCTION deployment запрещён. Решение владельца от 15.12.2026 уточняет и заменяет ранее зафиксированное исключение создания CR: возможность вызова создания через интерфейс входит в scope, конкретная реализация — нет.

## 8. Открытые решения и расхождения

| Тема | Текущая трактовка / действие |
|---|---|
| READY Gate | Handover требовал сначала READY/ReleaseManifest, затем TESTING. DS-008 Overview от 02.12 явно переносит проверку TESTING на переход DRAFT → READY. Использовать новый порядок. |
| Терминология | Handover: ExecutionDefinition, DeploymentProfile, Server, ArtifactSource как сущность. Использовать актуальные ExternalJobDefinition, ExternalJobContractRevision, ActionProfile, InventoryHost, NexusRepository/ArtifactSource interface по Glossary и DS-007. |
| Component coordinates | Handover: ручной groupId. DS-007: автоматический выбор единственной найденной группы, явный выбор при неоднозначности; координаты неизменяемы после регистрации. |
| Manual completion | DS-009 содержит ранний OPEN по итоговому статусу. DS-008.5 и READY Gate определяют условия SUCCEEDED с MANUALLY_COMPLETED; ссылки DS-009 нуждаются в синхронизации. |
| Checksum | DS-008 Overview сохраняет старое OPEN, DS-007 явно требует SHA-256/SHA-512 и проверку целевого Nexus; при несовместимости решение отдельно. |
| DS-005 | Общий пакет из Jenkins не утверждён; для Ansible открыты policy аутентификации, unique ID, Ansible Survey/extra_vars, Ansible SCM Branch Override, UI, lifecycle и acceptance. |
| DS-006 | Спецификация отсутствует в main, необходимо собрать детальные требования из DS-007, Glossary и обсуждений. |
| Release Management | Revision/concurrency редактирования и атомарный READY, READY → DRAFT при активном DeploymentExecution, финальный статус после production, детальный lifecycle и API открыты. |
| Configuration | Маппинг DS-generated параметров на внешние Jenkins/Ansible Jobs, защита overrides, принятие контрактов и реакция на drift; детали DS-008.1 и будущего этапа. |
| Execution | Реализация distributed locks, таймауты, критерии подтверждения STOP/START, correlation и recovery; не считать решёнными. |
| Governance | Точная привязка CR из внешней системы управления Change Requests к окружению, окну и DeploymentExecution, повторная проверка, RBAC и корпоративный secret management. Для PRD-16 открыты модель подключения и аутентификация, данные запроса и результата создания CR, контракт получения статуса/approvals, выбор подключения, момент и способ вызова создания CR, ошибки, идемпотентность и критерии приёмки. |
| Product acceptance | KPI/SLA, эксплуатационные требования, реальные корпоративные интеграции и явная приёмка не подтверждены этим документом. |

## 9. Организация разработки и статус

PRD описывает продукт и критерии результата; [Requirements Index](REQUIREMENTS_INDEX.md) — карта согласованных решений, DS — подробные контракты, [Domain Model Glossary](DOMAIN_MODEL_GLOSSARY.md) — терминология, [Engineering Guidelines](ENGINEERING_GUIDELINES.md) — правила реализации и проверки, [Acceptance Roadmap](ACCEPTANCE_ROADMAP.md) — порядок приёмки. GitHub Issues — рабочие задачи, не источник автоматического утверждения новых требований.

Последняя проверенная перед созданием PRD ветка main содержала merge DS-003 (24156d3, 06.12.2026); открытые issues и наличие кода не равны приёмке владельцем. DS-004 требования закрыты, DS-005 PARTIAL, DS-006 отдельного файла нет, DS-007–009 содержат согласованные архитектурные решения и открытые детали. Не считать более поздние ветки или реализации проверенными этим PRD.

Предложение для Harness Engineering (не утверждённый новый процесс): для каждой задачи указывать PRD/DS/Q-ID, конкретные критерии приёмки, входные ограничения, тесты и доказательства результата. После ревью владельца обновлять PRD и первичные требования согласованно, не превращать допущения AI в бизнес-решения. Код и существующие спецификации данным черновиком не изменяются.

## 10. Источники и ограничения версии 0.1

Основа: Architecture Handover 14.11.2026 (проектный файл), main репозитория Dvdav/deployment-system, Requirements Index, Acceptance Roadmap, Glossary, доступные разделы DS-005/007/008/009 и каталог DS/Issues. DS-001–004 и часть DS-008 в этой итерации консолидированы по индексам, связанным issues и обзорным разделам; полная построчная сверка каждого критерия, комментариев и исходного кода не проведена. Не выдавать черновик за окончательное согласование. При следующем ревью закрывать пробелы по первичным разделам и фиксировать источник каждого изменения.
