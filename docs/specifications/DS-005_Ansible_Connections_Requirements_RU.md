# DS-005 — Ansible Connections & Job Templates

**Статус:** PLANNED / PARTIAL — номер и ранее согласованные архитектурные границы зафиксированы, отдельные функциональные требования ещё не утверждены.
**Дата:** 04.12.2026.
**Этап:** после DS-004 Jenkins, перед DS-006 Component Registry.

## 1. Ранее согласованные границы

- Ansible — отдельный экран и этап функциональной приёмки. Подключения Ansible, регистрация Job Templates и синхронизация Survey предусмотрены планом приёмки; отсутствующие параметры не выдумывать.
- Общая доменная модель ExternalJobDefinition и ExternalJobContractRevision для Jenkins/Ansible. Не дублировать механизмы хранения jobs без необходимости. Привязка внешнего job к компоненту, окружению и операции выполняется через ActionProfile на последующем этапе Component Environment Configuration.
- Переиспользование общего интерфейса CheckResult/checkConnection/checkResource предусмотрено DS-003 §4; AnsibleCheckService относится к соответствующему этапу. Особенности провайдера сохраняются.
- Общий принцип эффективных параметров: явный override ActionProfile, иначе доступный default внешнего job. Не вводить дополнительную глобальную иерархию defaults в MVP. Реальный запуск и orchestration относятся к DS-009.

Источники: [Acceptance Roadmap](../ACCEPTANCE_ROADMAP.md), [Domain Model Glossary](../DOMAIN_MODEL_GLOSSARY.md), [DS-003](DS-003_Nexus_Connections_Technical_Spec_RU.md) §4, [DS-004](DS-004_Jenkins_Connections_Requirements_RU.md) §2, Architecture Handover §6 в непротиворечащей части.

## 2. Открыто для обсуждения

- Ansible-специфичные credentials, проверка сервера, регистрация и идентичность Job Templates.
- Survey, Extra Variables, типы/defaults параметров, особенности синхронизации, жизненный цикл, UI, диагностика, безопасность и критерии приёмки.
- Применимые правила Jenkins/Nexus переносить только после подтверждения области применимости владельцем. Не считать согласованным новый пакет требований автоматически.
- Административный аудит Ansible: срок реализации отдельно не утверждён.

Не является Ready for Implementation или Accepted. Код и задачи реализации не входят в перенумерацию.
