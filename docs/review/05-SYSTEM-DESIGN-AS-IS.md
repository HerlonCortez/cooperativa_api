# 05 — System Design AS-IS

**Commit:** [`b0aeed49`](https://github.com/HerlonCortez/cooperativa_api/commit/b0aeed49be0a5455878b6e3258c4848257a77e10)

Este documento descreve **somente** o que foi verificado no repositório. Componentes ausentes (Security, Actuator, CI, migrations) **não** aparecem como se existissem.

## Propósito do sistema

Backend REST para votação cooperativa: pautas, sessões temporizadas, registro de votos, apuração e telas SDUI.

## Atores e fronteiras

| Ator | Interação |
|---|---|
| Cliente HTTP / app móvel | Consome `/v1/**` (REST e SDUI) |
| Operador/desenvolvedor | Sobe Compose, usa Swagger |
| Serviço User Info (externo) | `GET /users/{cpf}` via Feign |

## Inventário de componentes (verificado)

| ID | Componente | Tecnologia | Camada |
|---|---|---|---|
| C1 | `Application` | Spring Boot 4.1.1 | Bootstrap |
| C2 | Controllers REST/SDUI | Spring Web MVC | Delivery |
| C3 | Services de domínio | Spring `@Service` | Application/Domain |
| C4 | Repositórios JPA | Spring Data JPA | Persistence adapter |
| C5 | `UserInfoClient` | OpenFeign | External adapter |
| C6 | `CpfValidationServiceImpl` | Resilience4j CB | Application/Integration |
| C7 | `GlobalExceptionHandler` | `@RestControllerAdvice` | Delivery |
| C8 | PostgreSQL 15 | RDBMS | Data store |
| C9 | springdoc | OpenAPI UI | Delivery |
| C10 | Docker Compose app+db | Containers | Deploy local |

**Não verificado / ausente:** autenticação, Actuator, migrations, message broker, cache, CI.

## Stack

Java 21 · Spring Boot 4.1.1 · Web MVC · Data JPA · Validation · PostgreSQL · OpenFeign · Resilience4j · springdoc · Lombok · Maven · Docker

## Diagramas

### Contexto (C4 L1)

```mermaid
C4Context
  title cooperativa_api — Contexto AS-IS
  Person(mobile, "Cliente HTTP/App", "Consome API REST e SDUI")
  System(api, "cooperativa_api", "Votação cooperativa")
  System_Ext(userInfo, "User Info API", "Validação de CPF/elegibilidade")
  SystemDb(db, "PostgreSQL", "Pautas, sessões, votos")
  Rel(mobile, api, "HTTPS/HTTP JSON")
  Rel(api, userInfo, "HTTP Feign GET /users/{cpf}")
  Rel(api, db, "JDBC")
```

### Containers (C4 L2)

```mermaid
C4Container
  title cooperativa_api — Containers AS-IS
  Person(user, "Cliente")
  Container_Boundary(compose, "Docker Compose local") {
    Container(app, "voto-api", "Spring Boot JAR", "REST + SDUI + JPA")
    ContainerDb(pg, "postgres", "PostgreSQL 15", "db_cooperativa")
  }
  System_Ext(userInfo, "user-info.herokuapp.com", "Elegibilidade")
  Rel(user, app, "HTTP :8080")
  Rel(app, pg, "JDBC :5432")
  Rel(app, userInfo, "HTTPS Feign")
```

### Componentes internos

```mermaid
flowchart TB
  subgraph delivery [controller]
    AC[AgendaControllerImpl]
    SC[VotingSessionControllerImpl]
    VC[VoteControllerImpl]
    UC[VotingUIControllerImpl]
    GEH[GlobalExceptionHandler]
  end
  subgraph domain [domain.service.impl]
    AS[AgendaServiceImpl]
    SS[VotingSessionServiceImpl]
    VS[VoteServiceImpl]
    CS[CpfValidationServiceImpl]
  end
  subgraph infra [infrastructure]
    AR[AgendaRepository]
    SR[VotingSessionRepository]
    VR[VoteRepository]
    FE[UserInfoClient]
  end
  DB[(PostgreSQL)]
  EXT[User Info API]
  AC --> AS
  SC --> SS
  VC --> VS
  UC --> AS
  UC --> CS
  AS --> AR
  SS --> SR
  SS --> AS
  VS --> VR
  VS --> SS
  VS -.->|injetado não usado| CS
  CS --> FE
  AR --> DB
  SR --> DB
  VR --> DB
  FE --> EXT
```

### Sequência — registro de voto via REST (caminho real)

```mermaid
sequenceDiagram
  participant Client
  participant VoteControllerImpl
  participant VoteServiceImpl
  participant VotingSessionService
  participant VoteRepository
  participant DB as PostgreSQL
  Client->>VoteControllerImpl: POST /v1/votos
  VoteControllerImpl->>VoteServiceImpl: castVote
  Note over VoteServiceImpl: @Transactional + synchronized
  VoteServiceImpl->>VotingSessionService: getAgendaId
  VotingSessionService->>DB: find sessão
  VoteServiceImpl->>VoteServiceImpl: isAberta?
  VoteServiceImpl->>VoteRepository: existsByPautaIdAndAssociadoId
  VoteServiceImpl->>VoteRepository: save
  VoteRepository->>DB: INSERT
  Note over VoteServiceImpl: CpfValidationService NÃO é chamado
  VoteControllerImpl-->>Client: 201
```

### Sequência — SDUI (validação CPF na tela)

```mermaid
sequenceDiagram
  participant Client
  participant UI as VotingUIControllerImpl
  participant CPF as CpfValidationServiceImpl
  participant Feign as UserInfoClient
  participant Agenda as AgendaService
  Client->>UI: POST /v1/telas/selection-vote
  UI->>CPF: validateMemberIsEligibleToVote
  CPF->>Feign: GET /users/{cpf}
  Feign-->>CPF: status
  UI->>Agenda: getAgendaId
  UI-->>Client: SELECAO com body url /v1/votos
```

### ERD

```mermaid
erDiagram
  PAUTA ||--o| SESSAO_VOTACAO : possui
  PAUTA ||--o{ VOTO : recebe
  PAUTA {
    long id PK
    string titulo
    string descricao
    datetime data_criacao
  }
  SESSAO_VOTACAO {
    long id PK
    long pauta_id FK UK
    datetime data_abertura
    datetime data_fechamento
  }
  VOTO {
    long id PK
    long pauta_id FK
    string associado_id
    string opcao_voto
    datetime data_voto
  }
```

Constraint adicional: unique `(pauta_id, associado_id)` em `VOTO`.

## Topologia de deploy (local)

Compose: serviço `app` (JAR Corretto 21) + `postgres:15` com volume e healthcheck. Dockerfile **não** compila a app (espera JAR em `target/`).

## Limitações arquiteturais atuais (fatos)

- Elegibilidade só no adapter SDUI
- Possível mismatch de contrato SDUI/voto
- `synchronized` + unique: integridade no DB; contenção e erros de conflito pouco tratados na API
- Sem authn/authz, migrations, Actuator, CI
- Documentação de design parcialmente aspiracional vs código

Detalhes: [01](01-TECHNICAL-REVIEW.md), [03](03-DATABASE-CONCURRENCY-SECURITY.md).
