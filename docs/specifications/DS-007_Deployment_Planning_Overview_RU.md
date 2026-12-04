# DS-007 — Deployment Planning: обзор и декомпозиция
**Проект:** Deployment System · **Дата:** 19.11.2026 · **Статус:** согласованная архитектура; технические спецификации частей требуют детализации перед реализацией.

**Терминология:** [Domain Model Glossary](../DOMAIN_MODEL_GLOSSARY.md).

## Цель
Сформировать проверяемый и фиксируемый DeploymentPlan на основании снимка текущего состава DRAFT либо immutable ACTIVE ReleaseManifest для READY, размещения компонентов по ComponentEnvironmentConfig и ComponentInventoryHost (ссылки на InventoryHost), ActionProfile/ExternalJobDefinition и ComponentDependency. DeploymentPlan описывает *что, где и в каком порядке* делать. DeploymentExecution/история фиксирует *что произошло*. Настоящий запуск Jenkins/Ansible и Temporal orchestration относятся к DS-008.

## Шесть частей
1. [DS-007.1 — Basic Planning](DS-007.1_Basic_Planning_RU.md) — состав, targets, операции, проверки.
2. [DS-007.2 — Dependency-aware Planning](DS-007.2_Dependencies_RU.md) — прямые/транзитивные зависимости, внешние сервисы и отказ от STOP/START.
3. [DS-007.3 — Plan UI](DS-007.3_Plan_UI_RU.md) — фактический порядок операций, DnD, warnings/acknowledgements.
4. [DS-007.4 — Smart Redeployment](DS-007.4_Smart_Redeployment_RU.md) — последнее известное состояние по серверам и Force Redeploy.
5. [DS-007.5 — Execution Lifecycle Rules](DS-007.5_Execution_Lifecycle_RU.md) — семантика статусов, ручные решения, аудит (без реализации Temporal).
6. [DS-007.6 — Concurrency & Safety](DS-007.6_Concurrency_Safety_RU.md) — взаимные блокировки и безопасная конкуренция.

## Сквозные утверждённые ограничения
- Immutable ReleaseManifest создаётся только при DRAFT → READY. Для DRAFT сохраняется неизменяемый снимок состава и фактических артефактов в DeploymentExecution; ссылка на Manifest отсутствует. Для READY используется только ACTIVE Manifest. Snapshot DeploymentPlan при запуске неизменяем; версия артефакта в плане не редактируется.
- Операции: STOP, DEPLOY, START, VALIDATE; STOP/START/VALIDATE настраиваемые; VALIDATE — после последней операции, приводящей сервис в рабочее состояние.
- Между независимыми компонентами — последовательное выполнение по умолчанию с ручной перестановкой, только если ограничения зависимостей соблюдены. На необходимых серверах одного компонента — ALL_AT_ONCE.
- Dependency graph автоматически обнаруживается; никакого молчаливого STOP/START компонентов вне Release.
- DS history, а не опрос серверов, служит источником *последнего известного* установленного артефакта и результатов операций. Не выдавать это за подтверждение реального runtime-состояния.
- Автоматический rollback/recovery workflow, HA-awareness, параллельное исполнение независимых компонентов — вне MVP.

## Граница с DS-008
DS-007 задаёт правила формирования, проверки, хранения результатов и реакций оператора. DS-008 отвечает за Temporal Workflow/Activities, запуск/мониторинг Jenkins и Ansible, correlation, повторное подключение к внешним jobs, реальное исполнение шагов и техническое восстановление.

## Вопросы для детализации без фиктивного утверждения
- Точная физическая схема таблиц/API, технический формат plan snapshot, правила пересчёта при изменениях конфигурации.
- Нужны ли STOP/START при специализированных deploy jobs, которые управляют процессом сами; способ конфигурации такой семантики.
- Разграничение результатов операции, компонента и всего Execution, в т.ч. невозможность операционного завершения.
- Механизм durable distributed locks и точка их атомарного захвата.
- ServiceNow CR: перенос release-level проверок на READY согласован; точная привязка CR к окружению, окну и конкретному Execution и необходимость повторной проверки ещё не согласованы. Не считать CR отменённым.
- DS-006: обязательность checksum и поведение при его отсутствии, точки повторной проверки Nexus и технические детали API остаются открытыми. Без подтверждённой идентичности нельзя засчитать тестовый deployment для READY.
- Release Management: атомарная проверка состава при READY и политика изменения Release при активном Execution; терминальное состояние после production rollout (включая несколько PROD) не согласовано.

## READY Gate — согласовано 02.12.2026
- DRAFT допускает deployment в DEVELOPMENT (SNAPSHOT и RELEASE) и TESTING (только RELEASE); PRODUCTION запрещён. READY допускает deployment в соответствии с теми же ограничениями типов артефактов и активным Manifest.
- Для DRAFT не создаётся предварительный/CANDIDATE Manifest. Перед исполнением фиксируется состав и точная идентичность фактически выбранных артефактов в неизменяемом snapshot DeploymentExecution; последующее изменение Release или Registry не изменяет этот snapshot.
- Переход DRAFT → READY блокируется, пока история DS не подтверждает успешное развертывание текущего полного состава RELEASE-артефактов данного Release хотя бы в одном окружении группы TESTING (включая UAT; отдельный UAT gate не нужен). Успешный DEPLOY означает факт установки, не автоматически прохождение функциональных тестов. Оператор принимает решение о переводе в READY. Состояние SUCCEEDED допускает аудируемые MANUALLY_COMPLETED для необходимых операций (DS-007.5).
- При сопоставлении учитываются componentId, repository, groupId, artifactId, version, extension, classifier и подтверждённая идентичность содержимого (checksum/точный asset; контракт DS-006 ещё уточняется). Изменённый состав или идентичность требует подтверждённого успешного TESTING deployment нового состава; одной строки версии недостаточно. DEVELOPMENT deployment не является доказательством для READY. Проверки прежнего release-level Production Gate перенесены на DRAFT → READY.
- ReleaseManifest создаётся только после успешной проверки READY Gate, фиксирует все идентифицирующие поля артефактов и остаётся неизменяемым. Изменение extension/classifier в Component Registry применяется к DRAFT и новым Release; существующий READY сохраняет старые значения из Manifest, а запущенные и исторические Executions не изменяются. В MVP одна актуальная комбинация формата на компонент; история форматов/множественные форматы в Registry не нужны. Если соответствующий артефакт недоступен, сообщить оператору; не подменять его молча.
- Production Gate на уровне Release: только READY с ACTIVE Manifest; повторное требование TESTING success при каждом PROD deployment не нужно. Проверки targets/profiles/контрактов, безопасности и доступности конкретного deployment не отменяются. ServiceNow CR — отдельный открытый вопрос.
- Potential Downgrade по истории целевого окружения — предупреждение при планировании, не блокер (DS-007.3/4).
