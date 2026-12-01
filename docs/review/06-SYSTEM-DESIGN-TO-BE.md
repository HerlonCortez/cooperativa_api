# 06 — System Design TO-BE

**Commit base AS-IS:** [`b0aeed49`](https://github.com/HerlonCortez/cooperativa_api/commit/b0aeed49be0a5455878b6e3258c4848257a77e10)

Proposta **evolutiva** e proporcional: manter monólito Spring Boot + PostgreSQL. Sem microserviços, Kafka, Redis, Kubernetes, CQRS ou event sourcing.

## Objetivos

- Consistência das regras de elegibilidade e voto
- Respostas HTTP previsíveis em conflito/regra
- Integridade já garantida pelo banco + UX de erro adequada
- Testabilidade e evolução de schema
- Prontidão operacional **na medida** do uso real

![Cooperativa API — Arquitetura recomendada (TO-BE)](./system-design-image.png)

Visão consolidada da arquitetura evolutiva. A imagem complementa os diagramas Mermaid e as tabelas deste documento; **nada do desenho TO-BE foi aplicado ao código** — trata-se de proposta de mentoria sobre a base AS-IS.

## Classificação de componentes

| ID | Componente | Status |
|---|---|---|
| C1–C10 | Componentes AS-IS | **Existing and preserved** (com ajustes pontuais) |
| T1 | Validação de elegibilidade dentro de `castVote` / use case único | **Existing and improved** (CR-001) |
| T2 | Contrato SDUI alinhado ao DTO de voto | **Existing and improved** (CR-002) |
| T3 | Handler para unique violation + status de negócio coerentes | **Existing and improved** (CR-003, CR-006, CR-014) |
| T4 | Mascaramento/omissão de CPF em logs | **Existing and improved** (CR-005) |
| T5 | Migrations versionadas (Flyway/Liquibase) | **New and recommended** (CR-010) |
| T6 | Health da aplicação (Actuator básico) | **New and recommended** se houver deploy compartilhado (CR-018) |
| T7 | Multi-stage Dockerfile + healthcheck app | **Existing and improved** (CR-011) |
| T8 | Testes de invariantes / concorrência (+ DB efêmero se desejado) | **Existing and improved** (CR-016) |
| T9 | `Clock` injetável | **Optional future** (CR-023) |
| T10 | Autenticação/autorização | **Optional future** sob exposição real (CR-009) |
| T11 | CI mínimo (`mvn test`) | **Optional future** (CR-018) |
| T12 | Métricas de domínio | **Optional future** |

## Direção de dependência (compile-time desejada)

```mermaid
flowchart TB
  Controller --> ApplicationOrDomain
  ApplicationOrDomain --> DomainModel
  ApplicationOrDomain --> Ports
  Adapters --> Ports
  Adapters --> Frameworks
  note1[Hoje Ports ~= interfaces Spring Data — aceitável]
```

Não é obrigatório extrair ports hexagonais formais agora. O ganho imediato está em **regras no use case**, não em novas camadas.

## Runtime — voto TO-BE

```mermaid
sequenceDiagram
  participant Client
  participant VoteController
  participant VoteUseCase as VoteService_castVote
  participant CPF as CpfValidationService
  participant Session as VotingSessionService
  participant Repo as VoteRepository
  participant DB as PostgreSQL
  Client->>VoteController: POST /v1/votos
  VoteController->>VoteUseCase: castVote
  VoteUseCase->>CPF: validateMemberIsEligibleToVote
  alt inelegível ou validador indisponível fail-closed
    VoteUseCase-->>Client: 403/503 mapeado
  end
  VoteUseCase->>Session: getAgendaId + isAberta
  VoteUseCase->>Repo: exists / save
  alt unique violation
    Repo-->>VoteUseCase: DataIntegrityViolation
    VoteUseCase-->>Client: 409 negócio
  else ok
    DB-->>Client: 201
  end
```

## Consistência de dados

- **Preservar** `uk_pauta_associado` e unique de `pauta_id` na sessão
- Tratar conflito como regra de negócio (não 500)
- Remover dependência de `synchronized` como “segurança de integridade”; avaliar remoção por throughput
- Política de expiração documentada (validação no check vs commit antes do deadline)

## Integração externa

- Manter Feign + circuit breaker
- Fail-closed consciente, com HTTP mapeado
- Timeouts explícitos quando for endurecer produção
- Após CR-001, SDUI pode pré-validar (UX) e o voto revalida (segurança da regra)

## Segurança (proporcional)

| Ambiente | Recomendação |
|---|---|
| Local/educacional | Sem Security é aceitável; não logar CPF |
| API compartilhada/produção | Authn/authz por operação; segredos só por env; HTTPS |

## Observabilidade e deploy

Actuator health (+ DB) → Compose/orquestrador. Logs sem PII. Multi-stage Docker. Migrations no startup ou job de release. CI opcional.

## Mapeamento finding → mudança

| Finding | Mudança TO-BE |
|---|---|
| CR-001 | T1 |
| CR-002 | T2 |
| CR-003, CR-004, CR-006, CR-014 | T3 |
| CR-005 | T4 |
| CR-007 | Simplificar locking; unique + handler |
| CR-010 | T5 |
| CR-011 | T7 |
| CR-016 | T8 |
| CR-009, CR-018, CR-023 | T9–T12 opcionais |

## Trade-offs da proposta

- Revalidar CPF no voto aumenta acoplamento temporal ao serviço externo — coerente se elegibilidade for obrigatória
- Migrations exigem disciplina de schema — melhor que `ddl-auto: update` em ambientes duráveis
- Não introduzir complexidade distribuída cedo preserva o foco de aprendizado no domínio
