# Domain Model Glossary — Deployment System

**Актуализировано:** 02.12.2026  
**Назначение:** единый справочник названий доменных объектов, таблиц и связей для DS-спецификаций, Java-кода и PostgreSQL. Не является самостоятельным разрешением на реализацию или изменение бизнес-правил.

## 1. Статус и правила именования

- **Согласовано** — имя подтверждено обсуждением или актуальной DS-спецификацией.
- **Предлагаемое SQL-имя** — механическое преобразование согласованного имени в singular snake_case; не подтверждение отдельной физической таблицы. Физическую модель и миграции утверждать в спецификации соответствующего модуля.
- **Конфликт / открыто** — имя сохранено для трассируемости, но существование объекта или способ хранения не утверждены окончательно.
- Java domain names: PascalCase; PostgreSQL: singular snake_case (предлагаемое общее правило, соответствует существующим nexus_connection, nexus_repository, system_info). Сохранять один смысловой корень; регистр и разделители зависят от слоя.
- Не считать сервис, интерфейс, DTO, snapshot или value object автоматически отдельной таблицей.
- При изменении имени в согласованной модели обновлять этот справочник, затронутые DS-файлы, ERD, API/примеры и ссылки в одном согласованном изменении; не переписывать применённые Flyway migrations. Не менять исторические цитаты без обозначения контекста.
- Если требования расходятся, зафиксировать расхождение и согласовать его, а не выбирать новую архитектуру путём переименования.

## 2. Nexus — утверждённые имена и таблицы

| Domain name | PostgreSQL | Назначение | Связи / источник |
|---|---|---|---|
| NexusConnection | nexus_connection | Зарегистрированное подключение к Nexus, credentials, lifecycle и диагностика | 1:N с NexusRepository; DS-002 |
| NexusRepository | nexus_repository | Зарегистрированный репозиторий SNAPSHOT либо RELEASE; независимая диагностика | N:1 NexusConnection; M:N Component; DS-002/003 |
| ArtifactSource | нет | Java-интерфейс источника артефактов; NexusRepository — первая реализация | Не дублировать UUID, конфигурацию или credentials; DS-003 |

Не создавать таблицу artifact_source. Сетевые операции — в сервисе, не в persistence entity. Credentials принадлежат NexusConnection.

## 3. Согласованный каталог из обсуждения 29.11.2026

Все десять имён сохранены. Для SQL-имён ниже применяется предлагаемая конвенция из §1, если отдельная физическая схема ещё не согласована.

| Domain name | Предлагаемое SQL-имя | Назначение / смысл | Связи и примечания |
|---|---|---|---|
| Component | component | Каталог развёртываемых компонентов | Maven artifactId/name, groupId; M:N NexusRepository; DS-003/004 |
| Environment | environment | Каталог окружений | Группы DEVELOPMENT, TESTING, PRODUCTION |
| ComponentEnvironmentConfig | component_environment_config | Настройки компонента в конкретном окружении | Component + Environment |
| ActionProfile | action_profile | Конфигурация STOP/DEPLOY/START/VALIDATE и параметров конкретного действия | Component + Environment + operation; ссылка на ExternalJobDefinition |
| ComponentInventoryHost | component_inventory_host | Привязка компонента к хосту | Component ↔ InventoryHost; точные ключи и связь с окружением уточнить в DS-004/005 |
| ExternalJobDefinition | external_job_definition | Переиспользуемое описание внешнего Jenkins/Ansible job | Не привязано непосредственно к Component/Environment; выбирается через ActionProfile |
| ComponentConfigRevision | component_config_revision (не создавать до разрешения конфликта) | Ревизия конфигурации формата артефакта | Имя согласовано 29.11; необходимость хранения истории противоречит более позднему DS-003, см. §6 |
| ComponentDependency | component_dependency | Направленная техническая зависимость компонентов | Component → Component; DS-006.2 |
| InventoryHost | inventory_host | Хост Ansible Inventory | Используется ComponentInventoryHost; физическую модель окружений уточнить |
| ExternalJobContractRevision | external_job_contract_revision | Ревизия контракта параметров внешнего job | N:1 ExternalJobDefinition; параметры/ветки и способ хранения уточнить |

ComponentEnvironmentConfig и ActionProfile не являются синонимами: первый описывает настройки компонента в окружении, второй — конкретное действие и связь с внешним job.

## 4. Другие объекты, явно названные в актуальных DS

Имена взяты из текущих спецификаций; отдельные таблицы не считаются автоматически утверждёнными.

| Domain name | SQL-имя / хранение | Назначение | Источник |
|---|---|---|---|
| Release | release (предлагаемое) | Рабочий релиз DRAFT/READY | DS-003/006 |
| ReleaseComponent | release_component (предлагаемое) | Выбранные компонент, repositoryId и логическая версия | DS-003 |
| ReleaseManifest | release_manifest (предлагаемое) | Неизменяемый снимок точных RELEASE-артефактов, создаваемый при DRAFT → READY | DS-003/006 |
| DeploymentPlan | не утверждено | Проверяемый план операций: что, где и в каком порядке | DS-006 |
| DeploymentExecution | deployment_execution (предлагаемое) | Конкретный запуск, неизменяемый snapshot состава и плана, история результата | DS-006/007 |
| DeploymentStep | deployment_step (предлагаемое) | Операция над Component + Environment + Server/host в рамках исполнения | DS-006.5 |
| OperatorDecision | не утверждено | Решение оператора после ошибки, причина и аудит | DS-006.5/007; Handover |
| system_info | system_info (утверждено) | Техническая таблица bootstrap, не бизнес-сущность | DS-001, Flyway V1 |

DRAFT Execution не требует Manifest; READY Execution ссылается на конкретный ACTIVE ReleaseManifest. Не создавать Manifest для DRAFT. Физическую структуру snapshots, steps, decisions и других данных определить при реализации соответствующих модулей.

## 5. Старые названия и соответствия

| Старое название | Актуальное / целевое имя | Комментарий |
|---|---|---|
| ComponentEnvironment | ComponentEnvironmentConfig | Согласованное переименование |
| DeploymentProfile | ActionProfile | Согласованное переименование |
| ExecutionDefinition | ExternalJobDefinition | Согласованное переименование |
| ExecutionContractRevision | ExternalJobContractRevision | Соответствие по назначению в согласованном каталоге |
| ComponentDeploymentTarget | ComponentInventoryHost | Соответствие по назначению; проверить кардинальности и ключи перед заменой |
| ArtifactSource (таблица/сущность Nexus) | NexusRepository | ArtifactSource остаётся интерфейсом; DS-002/003 |
| DeploymentTemplate | Не использовать как отдельный каталог собственных defaults | Handover: заменён моделью внешнего job и профиля действия |

Не выполнять слепую замену Server/EnvironmentServer на InventoryHost: точное соответствие физических хостов, inventory hosts и принадлежности окружению не восстановлено. ComponentArtifactSource из Handover — устаревшее имя связи с прежней моделью ArtifactSource; актуальная семантика Component ↔ NexusRepository M:N подтверждена, имя связующей таблицы не подтверждено. Не придумывать имя без согласования. Названия DeploymentController, ExecutionBranch, ExecutionParameterDefinition, ParameterOverride, ChangeRequestReference из Handover требуют сверки с новыми спецификациями; не считать утверждёнными физическими таблицами.

## 6. Открытые расхождения

1. **ComponentConfigRevision:** в согласованном каталоге от 29.11 описывает ревизии формата артефакта. Более поздний DS-003 от 02.12 предусматривает одну актуальную комбинацию extension/classifier на Component и прямо исключает историю форматов в Component Registry; исторические значения сохраняются в Manifest/Execution. До отдельного разрешения конфликта не вводить таблицу ревизий формата.
2. **InventoryHost / EnvironmentServer / Server:** уточнить структуру связей с Environment, не подменять понятия автоматически.
3. **Component ↔ NexusRepository:** согласована связь M:N, не найдено подтверждённое актуальное имя join table.
4. **Физическая модель:** для объектов без утверждённого SQL-имени варианты в §3–4 являются предложением по конвенции, не готовыми миграциями. Не добавлять преждевременные таблицы будущих модулей.
5. **DS-006:** ещё использует ряд старых имён. Их синхронизация с этим справочником — отдельный целевой проход с проверкой смысла, а не массовая замена текста.

## 7. Источники

- Обсуждение модели и десяти названий 29.11.2026; подтверждение переименования ExecutionDefinition → ExternalJobDefinition.
- [DS-001 Foundation](specifications/DS-001_Foundation_Technical_Spec_RU.md).
- [DS-002 Nexus Connections](specifications/DS-002_Nexus_Connections_Technical_Spec_RU.md), §6.
- [DS-003 Artifact Sources](specifications/DS-003_Artifact_Sources_Technical_Spec_RU.md), редакция 02.12.2026.
- [DS-006 Deployment Planning](specifications/DS-006_Deployment_Planning_Overview_RU.md), [DS-006.5 Execution Lifecycle](specifications/DS-006.5_Execution_Lifecycle_RU.md).
- [DS-007 Deployment Execution](specifications/DS-007_Deployment_Execution_Decisions_RU.md).
- Architecture Handover от 14.11.2026 — исторический контекст, не источник более новых утверждённых имён.

DS-004 и DS-005 отдельных файлов в репозитории на момент актуализации не имеют. Дополнять глоссарий по мере согласования спецификаций; не превращать открытые вопросы в требования.
