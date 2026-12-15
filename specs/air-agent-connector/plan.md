# Tasks: Conector do Air Claude Accounts

**Branch**: `air-agent-connector`
**Specs**: [spec.md](spec.md)
**Architecture**: [architecture.md](architecture.md)
**Status**: Completed ✅

## Phase 1: Renomeação mecânica ✅ (~1h)

⚠️ CRITICAL: bloqueia as fases seguintes, porque muda os caminhos de todos os arquivos.

- [x] T001 [US8] Mover os diretórios de pacote `br/com/ksfreitas/agentseats` para `br/com/ksfreitas/airclaudeaccounts` em `src`, `shared/src` e `bridge/src` (main e test).
- [x] T002 [US8] Trocar os textos em todos os `.kt`, `.kts`, `.xml`, `.properties` e no `gradle.properties` e `settings.gradle.kts`, na ordem da tabela da Decisão 2.
- [x] T003 [US8] Renomear os arquivos: classes `AgentSeats*`, `ProjectSeatConfigurable` e os bundles `AgentSeatsBundle*.properties`.

**Checkpoint**: ✋ build e testes passam; o grep de `agentseats`/`Agent Seats` só encontra `specs/` e a migração.

## Phase 2: Migração, configurações e documentação ✅ (~1h)

- [x] T004 [P] [US8] `AirClaudeAccountsPaths.resolveHome` com os três casos e os testes (pasta nova existe; antiga movida; nenhuma).
- [x] T005 [P] [US3] `plugin.xml`: `parentId="com.intellij.air.settings"` nos dois configuráveis, a ação `ManageAccountsAction` no menu Tools e as chaves en e pt_BR.
- [x] T006 [P] [US8] AGENTS.md, README.md, CHANGELOG.md e `docs/manual-test.md`: nome novo, pasta nova, aviso para desinstalar o "Agent Seats" e possível novo login no macOS; regra de nomes atualizada; bloqueio do card e do ícone registrado.

**Checkpoint**: ✋ build, testes, `bumpBuild` e zip.

**Notes (2026-12-13)**:

- A Fase 1 foi refeita por um agente com PowerShell, porque o primeiro não podia mover pastas.
- O build final passou com 300 testes e nenhuma falha, e gerou `air-claude-accounts-0.1.2.zip`.
- O caminho das configurações nos documentos foi corrigido para Settings > AI > Air, porque a página do Air fica dentro do grupo "AI".

## Dependencies & Execution Order

A Fase 1 vem antes de tudo. Na Fase 2, T004, T005 e T006 tocam arquivos diferentes e rodam em paralelo.

## Implementation Strategy

Renomeação feita por um único agente, que é mecânica e toca tudo. Depois, três agentes em paralelo.

## Progress Tracking

⏳ Not Started · ⏰ In Progress · ✅ Completed
