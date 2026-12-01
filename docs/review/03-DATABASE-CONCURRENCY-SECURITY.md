# 03 — Persistência, concorrência e segurança

**Commit:** [`b0aeed49`](https://github.com/HerlonCortez/cooperativa_api/commit/b0aeed49be0a5455878b6e3258c4848257a77e10)

## Persistência e modelo de dados

### Modelo verificado

| Entidade | Tabela | Relação | Constraints relevantes |
|---|---|---|---|
| `Pauta` | `tb_pauta` | — | `titulo` not null |
| `SessaoVotacao` | `tb_sessao_votacao` | `@OneToOne` → `Pauta` (LAZY) | `pauta_id` **unique** |
| `Voto` | `tb_voto` | `@ManyToOne` → `Pauta` (LAZY) | **`uk_pauta_associado`** (`pauta_id`, `associado_id`) |

Evidência da unique de voto:

[`Voto.java` L10–17](https://github.com/HerlonCortez/cooperativa_api/blob/b0aeed49be0a5455878b6e3258c4848257a77e10/src/main/java/com/cooperativa/voto/api/domain/entity/Voto.java#L10-L17)

**Reconhecimento explícito:** essas constraints são decisões positivas. Elas protegem invariantes mesmo com múltiplas instâncias da aplicação. **Não** há recomendação de “criar unique de voto/sessão” — elas já existem.

### Schema evolution

### CR-010 — `ddl-auto: update` sem migrations versionadas

| | |
|---|---|
| **Classificação** | Medium |
| **Confiança** | Confirmed |

[`application.yml` L10–11](https://github.com/HerlonCortez/cooperativa_api/blob/b0aeed49be0a5455878b6e3258c4848257a77e10/src/main/resources/application.yml#L10-L11)

Para estudo local, `update` acelera o ciclo. Para ambientes compartilhados/produção, migrations (Flyway/Liquibase) dão histórico, review e rollback previsível. Isso é **prontidão evolutiva**, não um bug do domínio atual.

Fetch LAZY sem cascades agressivos é saudável. Controllers que acessam `pauta` após o repositório provavelmente se beneficiam do Open Session In View default do Spring Boot (não desabilitado no YAML) — comportamento típico, com trade-off conhecido de queries tardias.

---

## Transações

| Operação | `@Transactional` | Observação |
|---|---|---|
| `AgendaServiceImpl.createAgenda` | Sim | OK |
| `VoteServiceImpl.castVote` | Sim | Ver CR-007 |
| `VotingSessionServiceImpl.openSession` | Não | Race + unique: ver CR-006 |
| `VoteServiceImpl.countVotes` | Não | Três counts separados: CR-022 |

---

## Concorrência e idempotência

### CR-006 — Conflito de persistência sob concorrência (unique já existe)

| | |
|---|---|
| **Classificação** | Medium |
| **Confiança** | Potential (erro HTTP); Confirmed (constraint impede duplicata) |

**O que está certo**

1. Check de aplicação: `existsByPautaIdAndAssociadoId`
2. Constraint `uk_pauta_associado`

**O que pode acontecer em corrida**

Duas requisições do mesmo associado, na mesma pauta:

1. Ambas passam no `exists` (ainda não há linha commitada)
2. Ambas tentam `save`
3. O banco aceita **uma** e rejeita a outra com violação de unique
4. Hibernate/Spring traduz isso tipicamente em `DataIntegrityViolationException` (ou `ConstraintViolationException` encapsulada)
5. `GlobalExceptionHandler` **não** mapeia essa exceção → resposta tende a **500**, não a mensagem de negócio amigável

Ou seja: **integridade dos dados tende a se manter**; a lacuna é **tratamento de erro / experiência do cliente**.

Sequência ilustrativa (sessão única JVM ou multi-instância):

```mermaid
sequenceDiagram
  participant A as RequestA
  participant B as RequestB
  participant S as VoteService
  participant DB as PostgreSQL
  A->>S: castVote mesmo CPF
  B->>S: castVote mesmo CPF
  S->>DB: exists? false
  S->>DB: exists? false
  S->>DB: INSERT voto A
  S->>DB: INSERT voto B
  DB-->>S: OK commit A
  DB-->>S: unique violation B
  Note over S: Sem handler dedicado → 500 potencial
```

O mesmo raciocínio vale para abertura concorrente de sessão (`existsByPautaId` + `pauta_id` unique).

**Sugestão**

Mapear violação da unique de voto para `RegraNegocioException` / 409 Conflict (ou rethrow de negócio). O check prévio continua útil para o caminho feliz sem exception.

**Como validar**

Teste de integração com duas threads/requisições paralelas no mesmo CPF/pauta: exatamente um 201 e o outro conflito de negócio — **zero** duplicatas na tabela.

---

### CR-007 — `synchronized`, proxy Spring e commit

| | |
|---|---|
| **Classificação** | Medium |
| **Confiança** | Confirmed (análise de proxy/TX); não implica duplicata persistida |

```26:27:src/main/java/com/cooperativa/voto/api/domain/service/impl/VoteServiceImpl.java
    @Transactional
    public synchronized void castVote(...)
```

`VoteServiceImpl` é bean **singleton**. `synchronized` na instância serializa entradas no método **naquela JVM**.

Ordem típica com proxy `@Transactional` (interceptor externo ao método):

```mermaid
sequenceDiagram
  participant C as Client
  participant P as SpringProxy
  participant M as castVote_synchronized
  participant DB as Database
  C->>P: castVote
  P->>P: begin transaction
  P->>M: acquire monitor / run body
  M->>DB: exists + save (flush possível)
  M-->>P: release monitor (método retornou)
  P->>DB: commit
  P-->>C: return
```

**Ponto central:** o monitor `synchronized` é liberado quando o método retorna, **antes** do commit conduzido pelo interceptor. Outra thread na mesma JVM pode entrar, ainda ver “não existe voto” sob `READ_COMMITTED`, e colidir na unique no flush/commit.

Implicações distintas:

| Dimensão | Efeito do `synchronized` | Efeito da unique |
|---|---|---|
| Integridade (sem duplicata) | Não é a garantia final | **É** a garantia |
| Throughput | Serializa **todos** os votos no bean (mesmo CPF/pautas diferentes) | Não serializa |
| Multi-instância | Não coordena | Continua válida |
| UX de erro | Não evita 500 se unique falhar sem handler | Exige CR-006 |

**Sugestão**

Não depender de `synchronized` para integridade. Manter a unique; tratar conflito (CR-006). Remover ou restringir o lock se a serialização global estiver limitando carga desnecessariamente. Lock otimista/`@Version` não é necessário só para unicidade de voto já coberta pela constraint.

**Não afirmado nesta review:** que votos duplicados sejam persistidos apesar de `uk_pauta_associado`.

---

### CR-008 — Expiração de sessão e momento da validação

| | |
|---|---|
| **Classificação** | Optional / Context-dependent |
| **Confiança** | Potential (cenário); regra de negócio não formalizada |

`isAberta()` usa `LocalDateTime.now()` no instante da validação dentro de `castVote`. Momentos distintos:

| Momento | O que ocorre |
|---|---|
| Chegada HTTP | Request entra no servidor |
| Validação de negócio | `session.isAberta()` |
| `save` / flush | Escrita ORM |
| Commit | Persistência visível |

**Interpretações de negócio possíveis**

1. **Validação no instante da regra:** se estava aberta na checagem, o voto é aceito mesmo que o commit ocorra após `dataFechamento` — comum e simples.
2. **Commit antes do deadline:** exige checagem mais rígida, clock confiável ou regra no banco — mais complexo; só faz sentido se a cooperativa exigir isso explicitamente.

Não classifico (1) como defeito. Se a regra for (2), aí sim haveria gap. Documentar a interpretação escolhida já reduz ambiguidade.

Não há job que “feche” a sessão; o fechamento é derivado do tempo. RF03 em `SYSTEM-DESIGN.md` fala em encerrar sessões — no código, o encerramento é temporal, sem endpoint de close manual.

---

### CR-021 — Consulta de resultado com sessão ainda aberta

| | |
|---|---|
| **Classificação** | Optional (decisão de negócio) |
| **Confiança** | Confirmed (comportamento); Context-dependent (se é problema) |

`countVotes` não exige sessão fechada. Isso pode ser:

- **Feature** (placar ao vivo), ou
- **Preocupação** (influência de votantes que veem parcial)

Só vira “defeito” se o regulamento da cooperativa exigir sigilo até o fim. Vale uma decisão explícita e, se necessário, um guard simples.

---

### CR-022 — Agregação em três queries

| | |
|---|---|
| **Classificação** | Low |
| **Confiança** | Potential |

```62:64:src/main/java/com/cooperativa/voto/api/domain/service/impl/VoteServiceImpl.java
        long totalVotos = voteRepository.countByPautaId(pautaId);
        long votosSim = voteRepository.countByPautaIdAndOpcao(pautaId, OptionVoteEnum.SIM);
        long votosNao = voteRepository.countByPautaIdAndOpcao(pautaId, OptionVoteEnum.NAO);
```

Sob escrita concorrente e isolamento default, o snapshot pode, em tese, ficar estranho por instantes (ex.: total ≠ sim+não se um commit entrar no meio). Risco baixo para o volume típico de assembleia; se quiser consistência de leitura mais firme, uma query de agregação (`GROUP BY opcao`) ou `@Transactional(readOnly=true)` com isolamento adequado são caminhos simples.

---

### CR-023 — Tempo e testabilidade

| | |
|---|---|
| **Classificação** | Low |
| **Confiança** | Confirmed |

`LocalDateTime.now()` aparece em sessão, entidades e `isAberta()`, sem timezone explícito (`Clock` / `Instant` + zona). Testes de borda de expiração ficam não determinísticos.

**Sugestão proporcional:** injetar `java.time.Clock` no serviço/entidade (ou validar tempo no serviço com clock). Não é bloqueante para o MVP.

---

## Integração externa e resiliência

### CR-024 — Comportamento do circuit breaker / fallback

| | |
|---|---|
| **Classificação** | Medium |
| **Confiança** | Confirmed (código); disponibilidade do Heroku **não verificada** |

`CpfValidationServiceImpl`:

- Sucesso com status ≠ `ABLE_TO_VOTE` → `AssociadoNaoAutorizadoException` (fail fechado para inelegível)
- Fallback do circuit breaker → `RuntimeException` genérica (“serviço temporariamente indisponível”) — também **fail-closed**
- `CpfInvalidoException` tem handler, mas **não é lançada** no fluxo atual; falhas Feign (404/timeout) tendem a abrir o breaker / cair no fallback sem mapeamento fino
- Timeout Feign específico **não** aparece customizado no YAML inspecionado (defaults do stack)

**Trade-off fail-open vs fail-closed**

| Política | Efeito |
|---|---|
| Fail-closed (atual no fallback) | Sem validador, ninguém vota pelo SDUI — mais seguro para elegibilidade |
| Fail-open | Assembleia continua se o provedor cair — risco de voto indevido |

Para cooperativa, fail-closed costuma ser a escolha certa **se** a elegibilidade for obrigatória. Isso reforça CR-001: a política precisa viver no caso de uso de voto, com erro HTTP mapeado (não 500 genérico).

---

## Segurança

### CR-009 — Autenticação e autorização

| | |
|---|---|
| **Classificação** | Optional (educacional) / High (se API pública em produção) |
| **Confiança** | Context-dependent |

Não há Spring Security. Para API local de estudo, isso é compreensível.

Se a API for exposta:

- Operações administrativas (criar pauta, abrir sessão, ver resultado sensível) pedem autenticação e autorização por papel
- Voto pode exigir identidade do associado (token/sessão), não só CPF no body
- Introduzir `spring-boot-starter-security` **sozinho** não “resolve segurança”: é preciso modelo de identidade, proteção de endpoints, gestão de segredos, HTTPS, etc.

### Segredos e superfície

- Senha default de desenvolvimento no YAML/Compose — aceitável localmente; não reutilizar em produção
- Swagger aberto — ok em dev
- CPF no payload SDUI de resposta — necessário ao fluxo atual; minimizar retenção em logs (CR-005)

### CR-005

Ver [01-TECHNICAL-REVIEW.md](01-TECHNICAL-REVIEW.md).

---

## Dependências (compatibilidade)

### CR-025 — Gestão de BOMs e versões pinadas

| | |
|---|---|
| **Classificação** | Optional |
| **Confiança** | Unverified em runtime |

Observado em [`pom.xml`](https://github.com/HerlonCortez/cooperativa_api/blob/b0aeed49be0a5455878b6e3258c4848257a77e10/pom.xml):

- Spring Boot parent **4.1.1** + Java 21
- OpenFeign **5.0.3** e Resilience4j **2.4.0** / `resilience4j-spring-boot4` pinados manualmente (sem `spring-cloud-dependencies` BOM aparente)
- springdoc **2.8.13** pinado
- Jackson JSR310 **2.22.2** pinado além do managed pelo parent

**Não declaro incompatibilidade** sem build/execução ou documentação oficial cruzada nesta review. Recomendação: preferir BOMs alinhados ao Boot 4 e validar `./mvnw test` no ambiente do autor.

---

## Cenários de validação sugeridos

1. Dois votos paralelos mesmo CPF/pauta → 1 sucesso + 1 conflito de negócio; 1 linha no banco  
2. `POST /v1/votos` com associado inelegível (mock) → rejeição sem SDUI  
3. Body SDUI literal → `/v1/votos`  
4. Sessão expirada → rejeição de negócio com status coerente  
5. Indisponibilidade do user-info → resposta de negócio/serviço, não stack trace  
6. (Opcional) `countVotes` sob carga de escrita — observar consistência sim/não/total
