# 08 — System Design Visual Handoff

Documento **autocontido** para um assistente externo (ex.: ChatGPT) gerar ilustrações profissionais de arquitetura.

O leitor **não** precisa acessar o repositório Git.

**Projeto:** cooperativa_api  
**Autor original:** Hérlon Cortez  
**Commit revisado:** `b0aeed49be0a5455878b6e3258c4848257a77e10`  
**Repositório:** https://github.com/HerlonCortez/cooperativa_api  

---

## Project Context

### Nome e propósito

API backend de **votação cooperativa**: cadastro de pautas, abertura de sessões de votação com duração configurável (padrão 1 minuto), registro de votos de associados identificados por CPF, apuração de resultado (APROVADA / REPROVADA / EMPATE) e fluxo **Server-Driven UI (SDUI)** que devolve estruturas de tela (FORMULARIO / SELECAO) para apps clientes.

### Escopo funcional verificado

1. Criar e consultar pauta  
2. Abrir sessão de votação (uma por pauta)  
3. Consultar sessão por pauta  
4. Registrar voto (SIM/NAO)  
5. Consultar resultado agregado  
6. Telas SDUI: identificação (CPF) e seleção de voto  
7. Validação externa de elegibilidade por CPF (**hoje somente no fluxo SDUI**)

### Requisitos não funcionais

**Observados no código (parciais):** consistência de voto único via constraint de banco; resiliência com circuit breaker na validação CPF; API documentada com OpenAPI; execução local via Docker Compose.

**Recomendações de mentoria (não são requisitos formais do autor):** respostas HTTP coerentes; elegibilidade no caso de uso de voto; logs sem CPF completo; migrations; health check; testes de invariantes; autenticação se houver exposição pública.

### Stack tecnológica verificada

- Java 21  
- Spring Boot 4.1.1  
- Spring Web MVC, Validation, Data JPA  
- PostgreSQL 15  
- OpenFeign, Resilience4j Circuit Breaker  
- springdoc-openapi  
- Lombok, Maven, Docker / Docker Compose  
- Testes: JUnit 5, Mockito  
- Performance: Apache JMeter (artefato no repo)

**Ausente no AS-IS:** Spring Security, Actuator, Flyway/Liquibase, message broker, Redis, Kubernetes, CI pipeline.

### Estilo arquitetural

Monólito modular Spring Boot em camadas: `controller` → `domain` (services + entidades JPA) → `infrastructure` (repositórios, Feign, exception handler). Intenção alinhada a Clean Architecture simplificada, sem ports hexagonais formais.

---

# Parte A — Ilustração AS-IS

## Architecture Inventory (AS-IS)

| ID | Nome | Responsabilidade | Tecnologia | Camada | Status | Dados / segurança |
|---|---|---|---|---|---|---|
| A-CLIENT | Cliente HTTP/App | Consome REST e SDUI | Qualquer HTTP client | Externo | Existing | Envia CPF no body |
| A-APP | voto-api | Aplicação monolítica | Spring Boot JAR | Application | Existing | Processa votos; logs podem conter CPF |
| A-CTRL-AGENDA | AgendaController | POST/GET pautas | Spring MVC | Delivery | Existing | Metadados de pauta |
| A-CTRL-SESSION | VotingSessionController | Abrir/consultar sessão | Spring MVC | Delivery | Existing | Janela temporal |
| A-CTRL-VOTE | VoteController | Registrar voto / resultado | Spring MVC | Delivery | Existing | CPF + opção |
| A-CTRL-UI | VotingUIController | Telas SDUI | Spring MVC | Delivery | Existing | Monta URLs/body; valida CPF |
| A-SVC-AGENDA | AgendaServiceImpl | Criar/buscar pauta | Spring Service | Domain | Existing | — |
| A-SVC-SESSION | VotingSessionServiceImpl | Abrir sessão; buscar por pauta | Spring Service | Domain | Existing | Default 1 min |
| A-SVC-VOTE | VoteServiceImpl | castVote + countVotes | Spring Service | Domain | Existing | `@Transactional` + `synchronized`; **não** chama validação CPF |
| A-SVC-CPF | CpfValidationServiceImpl | Elegibilidade + CB | Spring + Resilience4j | Domain/Integration | Existing | Fail-closed no fallback |
| A-REPO | JPA Repositories | Persistência | Spring Data JPA | Infrastructure | Existing | — |
| A-FEIGN | UserInfoClient | GET /users/{cpf} | OpenFeign | Infrastructure | Existing | CPF no path |
| A-GEH | GlobalExceptionHandler | Mapeia algumas exceções | ControllerAdvice | Infrastructure | Existing | Gap: unique violation, validation |
| A-DB | PostgreSQL | Armazena pauta/sessão/voto | PostgreSQL 15 | Data | Existing | Unique voto e sessão |
| A-EXT | User Info API | Diz se pode votar | HTTP externo | External | Existing | Disponibilidade não verificada |
| A-DOCS | springdoc | Swagger UI | springdoc | Delivery | Existing | API aberta |
| A-COMPOSE | Docker Compose | App + DB local | Docker | Deploy | Existing | Senha dev no compose |

## Connection Inventory (AS-IS)

| From | To | Direção | Protocolo | Sync/Async | Propósito |
|---|---|---|---|---|---|
| A-CLIENT | A-CTRL-* | → | HTTP JSON :8080 | Sync | Operações de negócio e SDUI |
| A-CTRL-AGENDA | A-SVC-AGENDA | → | in-process | Sync | Casos de pauta |
| A-CTRL-SESSION | A-SVC-SESSION | → | in-process | Sync | Sessão |
| A-CTRL-VOTE | A-SVC-VOTE | → | in-process | Sync | Voto/resultado |
| A-CTRL-UI | A-SVC-AGENDA | → | in-process | Sync | Título da pauta |
| A-CTRL-UI | A-SVC-CPF | → | in-process | Sync | Elegibilidade (só UI) |
| A-SVC-VOTE | A-SVC-SESSION | → | in-process | Sync | Sessão aberta? |
| A-SVC-VOTE | A-REPO | → | JDBC via JPA | Sync | exists/save/count |
| A-SVC-CPF | A-FEIGN | → | HTTP | Sync | Validar CPF |
| A-FEIGN | A-EXT | → | HTTPS | Sync | User info |
| A-REPO | A-DB | → | JDBC | Sync | Persistência |
| A-SVC-VOTE | A-SVC-CPF | (injeção sem uso) | — | — | Dependência morta no castVote |

## Business Flows (AS-IS)

### F1 — Registrar voto (REST)

1. Trigger: `POST /v1/votos` com `agendaId`, `textFieldId` (CPF), `vote`  
2. Controller → `castVote`  
3. TX inicia (proxy); método `synchronized`  
4. Busca sessão; `isAberta()` com `LocalDateTime.now()`  
5. `exists` voto; se sim, regra de negócio  
6. `save` voto; unique DB impede duplicata  
7. Método retorna (lock liberado); TX commit  
8. Sucesso 201  
9. **Não** valida elegibilidade externa  
10. Concorrência: unique protege dados; conflito pode virar 500  

### F2 — SDUI seleção

1. `POST /v1/telas/selection-vote` com `agendaId` + `textFieldId`  
2. Valida CPF via Feign/CB  
3. Retorna botões com URL `/v1/votos` e body contendo chave **`cpf`** (não `textFieldId`)  
4. Cliente que reenvia body literal pode falhar validação no voto  

### F3 — Apuração

1. `GET /v1/votos/resultado/{agendaId}`  
2. Três counts (total, SIM, NAO)  
3. Não exige sessão fechada  

## Data Model (AS-IS)

- **Pauta** 1 — 0..1 **SessaoVotacao** (`pauta_id` UNIQUE)  
- **Pauta** 1 — N **Voto**  
- **Voto:** (`pauta_id`, `associado_id`) UNIQUE `uk_pauta_associado`  
- Associado **não** é entidade; CPF é string `associado_id`  

## Deployment (AS-IS)

Docker Compose: `postgres` (healthcheck) + `app` (imagem a partir de JAR pré-buildado amazoncorretto:21). Porta 8080. Sem healthcheck da app.

## Mermaid AS-IS (referência)

```mermaid
flowchart LR
  Client --> API[voto-api Spring Boot]
  API --> PG[(PostgreSQL)]
  API --> EXT[User Info API]
  subgraph apiInternal [voto-api]
    CTRL[Controllers REST/SDUI]
    SVC[Domain Services]
    REP[JPA Repos]
    FEIGN[Feign+CB]
    CTRL --> SVC --> REP
    CTRL --> FEIGN
  end
```

## Limitações AS-IS a destacar visualmente

- Seta pontilhada ou nota: CPF validation **não** no caminho REST de voto  
- Cadeado no DB: unique constraints  
- Cadeado JVM: `synchronized` (limitado a uma instância)  
- Sem caixa de Security/Actuator/CI  

---

# Parte B — Ilustração TO-BE

## Objetivos visuais

Mostrar evolução **incremental** do mesmo monólito: regras no centro, DB constraints preservadas, handler de conflito, migrations e health opcionais. Sem novos sistemas distribuídos.

## Component Inventory (TO-BE)

Reutilize IDs A-* como **Existing and preserved**.

| ID | Nome | Status | Responsabilidade nova/ajustada |
|---|---|---|---|
| A-SVC-VOTE | VoteService / use case voto | **Improved** | Chama elegibilidade; trata unique |
| A-CTRL-UI | VotingUI | **Improved** | Body alinhado ao DTO de voto |
| A-GEH | Exception Handler | **Improved** | 409/4xx coerentes; CR-004 mensagens |
| A-SVC-CPF | CPF validation | **Preserved/Improved** | Fail-closed com HTTP claro |
| T-MIG | Flyway/Liquibase | **New recommended** | Schema versionado |
| T-ACT | Actuator health | **New recommended** (se deploy) | Liveness/readiness básica |
| T-DOCKER | Multi-stage image | **Improved** | Build reproduzível |
| T-CLOCK | Clock | **Optional** | Tempo testável |
| T-SEC | Security | **Optional** | Authn/authz se API pública |
| T-CI | CI pipeline | **Optional** | `mvn test` |

## Connection Inventory (TO-BE) — deltas

| From | To | Mudança |
|---|---|---|
| A-SVC-VOTE | A-SVC-CPF | **Passa a usar** (obrigatório no castVote) |
| A-REPO/A-DB | A-GEH | Violação unique → resposta 409 negócio |
| A-APP | T-MIG | Startup/migrate |
| Orquestrador | T-ACT | Health checks |

## Business Flow TO-BE — voto

1. `POST /v1/votos`  
2. Validate payload  
3. **validateMemberIsEligibleToVote** (fail-closed se CB aberto)  
4. Sessão aberta?  
5. Persistência; se unique conflict → 409 “já votou”  
6. 201  
7. SDUI continua UX antecipada, mas não é a única barreira  

## Data model TO-BE

Mesmo ERD. Constraints **preservadas**. Opcional: documentar política de resultado parcial / sessão fechada.

## Security / observability / deploy TO-BE

- Fronteira de confiança: app não confia no client para elegibilidade  
- Logs sem CPF completo  
- Compose com health app+db  
- Auth opcional desenhada como caixa tracejada  

## Mermaid TO-BE

```mermaid
flowchart LR
  Client --> API[voto-api improved]
  API --> PG[(PostgreSQL + migrations)]
  API --> EXT[User Info API]
  subgraph apiInternal [voto-api]
    CTRL[Controllers]
    VOTE[Vote use case]
    CPF[CPF validation+CB]
    REP[JPA]
    GEH[Exception mapping]
    CTRL --> VOTE
    VOTE --> CPF --> EXT
    VOTE --> REP --> PG
    GEH -.-> CTRL
  end
  Health[Actuator optional] -.-> API
  Sec[Security optional] -.-> CTRL
```

---

## Visual Composition Guidelines (ambas as imagens)

- Fundo branco  
- Landscape **16:9**  
- Estilo diagramas de arquitetura de software (C4 / boxes and arrows)  
- Agrupar: Cliente | Aplicação (camadas) | Dados | Externo  
- Setas rotuladas (HTTP, JDBC, Feign)  
- Sync sólido; async só se existir (AS-IS: tudo sync)  
- Ícones simples: Spring, PostgreSQL, Docker, HTTP  
- Poucos textos; legendas claras  
- **Não** inventar Kafka, Redis, K8s, API Gateway, etc.

### Legenda obrigatória

| Visual | Significado |
|---|---|
| Caixa sólida | Componente existente |
| Caixa com borda reforçada / badge Improved | Melhorado |
| Caixa tracejada New | Recomendado novo |
| Caixa pontilhada Optional | Evolução futura |
| Cilindro | Banco |
| Nuvem/caixa externa | Dependência externa |
| Cadeado DB | Constraint de integridade |
| Escudo tracejado | Security opcional |

---

## Final Image Generation Brief

Gere **duas** imagens separadas (não misturar AS-IS e TO-BE).

### Imagem 1 — AS-IS Architecture (16:9, fundo branco)

**Título:** cooperativa_api — Architecture AS-IS (commit b0aeed49)

**Layout sugerido (esquerda → direita):**

1. **Cliente HTTP/App**  
2. **voto-api (Spring Boot 4.1.1 / Java 21)** com três faixas empilhadas:  
   - Delivery: Agenda, Session, Vote, SDUI Controllers + Swagger  
   - Domain Services: Agenda, Session, Vote (`synchronized`+TX), CPF Validation  
   - Infrastructure: JPA Repositories, Feign Client, GlobalExceptionHandler  
3. **PostgreSQL 15** com notas: `uk_pauta_associado`, `pauta_id` unique na sessão  
4. **User Info API** (externo)

**Fluxos numerados:**

1. REST criar pauta / abrir sessão / votar / resultado  
2. SDUI: validação CPF → retorno de tela  
3. Feign para User Info (apenas a partir do caminho SDUI / CPF service)  
4. JDBC para PostgreSQL  

**Callout obrigatório:** “VoteService **não** chama validação CPF no AS-IS” (seta pontilhada Vote → CPF labeled “injected / unused”).

**Callout:** “Duplicate vote prevented by DB unique; unmapped conflict may surface as HTTP 500”.

**Rodapé:** Docker Compose local · sem Security · sem Actuator · sem migrations.

**Legenda** conforme tabela acima (só Existing + External + Data).

### Imagem 2 — TO-BE Architecture (16:9, fundo branco)

**Título:** cooperativa_api — Architecture TO-BE (evolutionary)

**Mesmo layout base**, com diferenças visuais:

- Seta **sólida** Vote use case → CPF Validation (eligibility enforced)  
- Exception Handler destacado: map unique → **409 Business Conflict**  
- SDUI e Vote DTO com badge **contract aligned**  
- Faixa inferior ou lateral: **Flyway/Liquibase** (New), **Actuator health** (New), **Security** (Optional dashed), **CI** (Optional)  
- PostgreSQL badge: constraints **preserved**  
- Remover ênfase de `synchronized` como garantia; nota: “integrity via DB unique; lock optional/removed”  
- Logs: ícone “PII minimized”

**Fluxo numerado principal:** Client → Vote API → Eligibility → Session check → Persist → (conflict handler | 201)

**Não incluir:** microserviços, filas, Redis, Kubernetes.

**Legenda completa:** Existing | Improved | New recommended | Optional | External | Database.

### Qualidade da arte

- Tipografia legível; evitar poluição  
- Cores só para categorias da legenda (não roxo genérico exagerado)  
- Setas com ponta e rótulo de protocolo  
- Fronteira tracejada “Trust boundary” em volta de voto-api  
- Indicar TX boundary no fluxo de voto (caixa “Transaction: castVote”)

---

## Failure scenarios (para anotações nos diagramas)

| Cenário | AS-IS | TO-BE desejado |
|---|---|---|
| Associado inelegível via REST voto | Voto pode ser aceito | Rejeição no use case |
| User Info fora | SDUI falha (RuntimeException); REST voto segue | Política fail-closed no voto + HTTP claro |
| Voto duplicado concorrente | Unique OK; possível 500 | Unique OK + 409 |
| Sessão expirada | Regra em memória; status HTTP inconsistente (404 body 400) | 409/422 alinhados |

---

## Notas finais para o gerador de imagem

- Baseie-se **apenas** neste documento  
- Não invente métricas de performance  
- Não unifique AS-IS e TO-BE numa figura só  
- Prefira clareza pedagógica para mentoria técnica  
