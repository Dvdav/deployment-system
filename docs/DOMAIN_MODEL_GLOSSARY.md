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
| NexusConnection | nexus_connection | Зарегистрированное подключение к Nexus, credentials, lifecycle и диагностика | 1:N с NexusRepository; DS-003 |
| NexusRepository | nexus_repository | Зарегистрированный репозиторий SNAPSHOT либо RELEASE; независимая диагностика | N:1 NexusConnection; M:N Component; DS-003/007 |
| ArtifactSource | нет | Java-интерфейс источника артефактов; NexusRepository — первая реализация | Не дублировать UUID, конфигурацию или credentials; DS-007 |

Не создавать таблицу artifact_source. Сетевые операции — в сервисе, не в persistence entity. Credentials принадлежат NexusConnection.

## 3. Согласованный каталог из обсуждения 29.11.2026

Девять имён из первоначального списка остаются актуальными после решения от 02.12.2026 об исключении истории форматов. Для SQL-имён ниже применяется предлагаемая конвенция из §1, если отдельная физическая схема ещё не согласована.

| Domain name | Предлагаемое SQL-имя | Назначение / смысл | Связи и примечания |
|---|---|---|---|
| Component | component | Каталог развёртываемых компонентов | Maven artifactId/name, groupId; M:N NexusRepository; DS-007/006 |
| Environment | environment | Каталог окружений | Группы DEVELOPMENT, TESTING, PRODUCTION |
| ComponentEnvironmentConfig | component_environment_config | Настройки компонента в конкретном окружении, включая Ansible settings | Component + Environment |
| ActionProfile | action_profile | Конфигурация STOP/DEPLOY/START/VALIDATE и параметров конкретного действия | Component + Environment + operation; ссылка на ExternalJobDefinition |
| ComponentInventoryHost | component_inventory_host | Привязка компонента в конкретном окружении к хосту inventory | ComponentEnvironmentConfig ↔ InventoryHost; точные ключи уточнить в DS-006/007 |
| ExternalJobDefinition | external_job_definition | Переиспользуемое описание внешнего Jenkins/Ansible job | Не привязано непосредственно к Component/Environment; выбирается через ActionProfile |
| ComponentDependency | component_dependency | Направленная техническая зависимость компонентов | Component → Component; DS-008.2 |
| InventoryHost | inventory_host | Хост Ansible Inventory | Используется ComponentInventoryHost; связь с Environment M:N через environment_inventory_host (DS-002 §3.19) |
| Environment ↔ InventoryHost (связь) | environment_inventory_host | Принадлежность хоста окружению | Составной PK (environment_id, inventory_host_id), оба поля FK; DS-002 §3.19 |
| ExternalJobContractRevision | external_job_contract_revision | Ревизия контракта параметров внешнего job | N:1 ExternalJobDefinition; параметры/ветки и способ хранения уточнить |

ComponentEnvironmentConfig и ActionProfile не являются синонимами: первый описывает настройки компонента в окружении, второй — конкретное действие и связь с внешним job.

## 4. Другие объекты, явно названные в актуальных DS

Имена взяты из текущих спецификаций; отдельные таблицы не считаются автоматически утверждёнными.

| Domain name | SQL-имя / хранение | Назначение | Источник |
|---|---|---|---|
| Release | release (предлагаемое) | Рабочий релиз DRAFT/READY | DS-007/008 |
| ReleaseComponent | release_component (предлагаемое) | Выбранные компонент, repositoryId и логическая версия | DS-007 |
| ReleaseManifest | release_manifest (предлагаемое) | Неизменяемый снимок точных RELEASE-артефактов, создаваемый при DRAFT → READY | DS-007/008 |
| DeploymentPlan | не утверждено | Проверяемый план операций: что, где и в каком порядке | DS-008 |
| DeploymentExecution | deployment_execution (предлагаемое) | Конкретный запуск, неизменяемый snapshot состава и плана, история результата | DS-008/009 |
| DeploymentStep | deployment_step (предлагаемое) | Операция над Component + Environment + InventoryHost в рамках исполнения | DS-008.5 |
| OperatorDecision | не утверждено | Решение оператора после ошибки, причина и аудит | DS-008.5/008; Handover |
| system_info | system_info (утверждено) | Техническая таблица bootstrap, не бизнес-сущность | DS-001, Flyway V1 |

DRAFT Execution не требует Manifest; READY Execution ссылается на конкретный ACTIVE ReleaseManifest. Не создавать Manifest для DRAFT. Физическую структуру snapshots, steps, decisions и других данных определить при реализации соответствующих модулей.

## 5. Старые названия и соответствия

| Старое название | Актуальное / целевое имя | Комментарий |
|---|---|---|
| ComponentEnvironment | ComponentEnvironmentConfig | Согласованное переименование |
| DeploymentProfile | ActionProfile | Согласованное переименование |
| ExecutionDefinition | ExternalJobDefinition | Согласованное переименование |
| ExecutionContractRevision | ExternalJobContractRevision | Соответствие по назначению в согласованном каталоге |
| ComponentDeploymentTarget | ComponentInventoryHost | Согласованное переименование; связь через ComponentEnvironmentConfig |
| Server | InventoryHost | Согласованное переименование; хост Ansible Inventory |
| ArtifactSource (таблица/сущность Nexus) | NexusRepository | ArtifactSource остаётся интерфейсом; DS-003/007 |
| DeploymentTemplate | Не использовать как отдельный каталог собственных defaults | Handover: заменён моделью внешнего job и профиля действия |

Server переименован в InventoryHost. EnvironmentServer не является автоматическим синонимом InventoryHost: связь InventoryHost ↔ Environment M:N согласована в DS-002 §3.1, физическая таблица environment_inventory_host согласована в §3.19; планирование использует ComponentEnvironmentConfig и ComponentInventoryHost. ComponentArtifactSource из Handover — устаревшее имя связи с прежней моделью ArtifactSource; актуальная семантика Component ↔ NexusRepository M:N подтверждена, имя связующей таблицы не подтверждено. Не придумывать имя без согласования. Названия DeploymentController, ExecutionBranch, ExecutionParameterDefinition, ParameterOverride, ChangeRequestReference из Handover требуют сверки с новыми спецификациями; не считать утверждёнными физическими таблицами.

## 6. Открытые расхождения

1. **InventoryHost / EnvironmentServer:** связь M:N и физическая структура environment_inventory_host с составным PK/FK согласованы в DS-002 §3.19; остальные ограничения и индексы уточнить; переименование Server → InventoryHost и связь ComponentInventoryHost через ComponentEnvironmentConfig согласованы.
2. **Component ↔ NexusRepository:** согласована связь M:N, не найдено подтверждённое актуальное имя join table.
3. **Физическая модель:** для объектов без утверждённого SQL-имени варианты в §3–4 являются предложением по конвенции, не готовыми миграциями. Не добавлять преждевременные таблицы будущих модулей.
4. **DS-008:** согласованные переименования синхронизированы в Overview и части Basic Planning, Dependencies, Smart Redeployment, Execution Lifecycle (02.12.2026; текущая нумерация DS-008).

## 7. Исключённые объекты

- **ComponentConfigRevision / component_config_revision** — исключены из модели MVP по решению от 02.12.2026. Приоритет имеет актуальный DS-007: Component хранит одну текущую комбинацию extension/classifier, а историческая идентичность артефакта сохраняется в неизменяемых ReleaseManifest и DeploymentExecution. Отдельную сущность и таблицу ревизий формата не создавать. Вопрос закрыт.

## 8. Источники

- Обсуждение модели и десяти названий 29.11.2026; подтверждение переименования ExecutionDefinition → ExternalJobDefinition.
- [DS-001 Foundation](specifications/DS-001_Foundation_Technical_Spec_RU.md).
- [DS-003 Nexus Connections](specifications/DS-003_Nexus_Connections_Technical_Spec_RU.md), §6.
- [DS-005 Ansible Connections](specifications/DS-005_Ansible_Connections_Requirements_RU.md), ранее согласованные границы.
- [DS-007 Artifact Sources](specifications/DS-007_Artifact_Sources_Technical_Spec_RU.md), редакция 02.12.2026.
- [DS-008 Deployment Planning](specifications/DS-008_Deployment_Planning_Overview_RU.md), [DS-008.5 Execution Lifecycle](specifications/DS-008.5_Execution_Lifecycle_RU.md).
- [DS-009 Deployment Execution](specifications/DS-009_Deployment_Execution_Decisions_RU.md).
- Architecture Handover от 14.11.2026 — исторический контекст, не источник более новых утверждённых имён.

DS-006 отдельного файла пока не имеет. [DS-002](specifications/DS-002_Environment_Management_RU.md) фиксирует частично согласованные требования к экрану Environments; логическая связь M:N согласована, физическая модель принадлежности хостов окружениям остаётся открытой. Дополнять глоссарий по мере согласования спецификаций; не превращать открытые вопросы в требования.
