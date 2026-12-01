# 02 — Review de arquitetura

**Commit:** [`b0aeed49`](https://github.com/HerlonCortez/cooperativa_api/commit/b0aeed49be0a5455878b6e3258c4848257a77e10)

## Organização atual

O projeto é um **monólito modular** Spring Boot, com pacotes:

```text
com.cooperativa.voto.api
├── controller      # REST + DTOs + SDUI
├── domain          # entidades, serviços, exceções de negócio
└── infrastructure  # JPA repos, Feign, handler, enums
```

Isso corresponde a uma **arquitetura em camadas pragmática**, com intenção alinhada a Clean Architecture (regras no centro, adapters na borda), sem ports/adapters formais nem módulos Maven separados.

Para o escopo atual (CRUD de pauta/sessão/voto + uma integração HTTP), esse nível de estrutura é adequado. Adicionar camadas só “para cumprir o diagrama” aumentaria custo sem benefício claro.

## Pontos fortes

- Separação visível entre entrega HTTP (`controller`) e orquestração de regras (`domain.service`)
- Interfaces de serviço (`AgendaService`, `VoteService`, etc.)
- DTOs na borda HTTP, evitando expor entidades diretamente em vários endpoints
- Integração externa isolada em `infrastructure.client` + serviço de aplicação `CpfValidationService`
- Tratamento global de algumas exceções em `infrastructure.exception`

## Análise de dependências

### Runtime (request flow)

```mermaid
flowchart LR
  Client[Cliente HTTP] --> Controller
  Controller --> DomainService[domain.service.impl]
  DomainService --> Repository[infrastructure.repository]
  DomainService --> CpfService[CpfValidationService]
  CpfService --> Feign[UserInfoClient]
  Repository --> DB[(PostgreSQL)]
  Feign --> Ext[User Info API]
```

### Compile-time (direção de dependência)

Hoje o **domínio depende de tipos de infraestrutura** em alguns pontos:

- Entidades JPA vivem em `domain.entity`
- `VoteService` / entidades usam `OptionVoteEnum` de `infrastructure.enums`
- Serviços de domínio dependem diretamente de interfaces Spring Data (`VoteRepository`, etc.)

Isso é comum em aplicações Spring “layered” e funciona bem em times pequenos. Não é, por si só, um defeito — é um **trade-off de acoplamento a frameworks**.

## Clean Architecture / Hexagonal — o que fazer (e o que não fazer)

### CR-013 — Entidades JPA no pacote de domínio

| | |
|---|---|
| **Classificação** | Optional (trade-off) |
| **Confiança** | Context-dependent |

**Não** trato anotações JPA em `Pauta` / `SessaoVotacao` / `Voto` como defeito arquitetural automático.

| Abordagem | Benefício | Custo |
|---|---|---|
| Entidade JPA rica no domínio (atual) | Menos mapeamento, entrega rápida, regras como `isAberta()` perto dos dados | Domínio acoplado ao JPA |
| Modelo de domínio puro + entidade de persistência | Domínio testável sem JPA; Dependency Rule mais estrita | Duplicação e mappers |
| Hexagonal com ports explícitos | Troca de adapters mais fácil | Cerimônia alta para este tamanho |

**Recomendação para este projeto:** manter o modelo atual enquanto o domínio couber em poucas entidades. Se no futuro o modelo crescer (associação, auditoria, múltiplos canais), aí sim avaliar ports de repositório e/ou separar persistência.

Mover `OptionVoteEnum` para um pacote de domínio (ou `domain.model`) é uma melhoria **pequena e de baixo risco**, se quiser deixar a intenção do voto mais próxima do negócio — não é urgente.

## Achados arquiteturais adicionais

### CR-012 — DIP inconsistente nos controllers

Já detalhado em [01-TECHNICAL-REVIEW.md](01-TECHNICAL-REVIEW.md). Preferir interfaces de serviço em todos os controllers.

### SDUI na camada de controller

`VotingUIControllerImpl` monta árvores de componentes e URLs. Faz sentido como **adapter de apresentação**. O ponto de atenção é CR-001: regras de elegibilidade não devem existir *somente* nesse adapter.

### Ausência de camada “application” explícita

Casos de uso estão nas `*ServiceImpl`. Para o tamanho atual, isso é aceitável. Extrair `CastVoteUseCase` só vale a pena se a orquestração crescer (elegibilidade + sessão + idempotência + eventos).

## Complexidade vs escopo

| Necessário agora? | Item |
|---|---|
| Não | Microserviços, Kafka, CQRS, event sourcing |
| Não | Módulos multi-jar só por pureza arquitetural |
| Sim, pontual | Invariantes de negócio no caso de uso (CR-001) |
| Útil, incremental | Handlers de erro coerentes; migrations; testes de regra |

## Melhorias recomendadas (proporcionais)

1. Garantir que **todo** caminho de voto passe pelas mesmas regras de domínio (CR-001).
2. Alinhar contrato SDUI/API (CR-002).
3. Homogeneizar injeção por interface (CR-012).
4. Opcionalmente reposicionar enums de negócio e reduzir imports mortos / ruído (`@Synchronized` não usado em `VoteService`).

## Trade-offs a preservar na conversa

O autor já equilibrou entrega e estrutura. A evolução TO-BE em [06-SYSTEM-DESIGN-TO-BE.md](06-SYSTEM-DESIGN-TO-BE.md) mantém o monólito Spring Boot e reforça consistência de regras, em vez de redesenhar o sistema.
