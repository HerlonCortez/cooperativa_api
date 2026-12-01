# 04 — Testes, performance, observabilidade e DevOps

**Commit:** [`b0aeed49`](https://github.com/HerlonCortez/cooperativa_api/commit/b0aeed49be0a5455878b6e3258c4848257a77e10)

> Achados baseados em **análise estática**. A suíte Maven e o JMeter **não** foram reexecutados nesta review.

## Estratégia de testes existente

Há **12** classes de teste (JUnit 5 + Mockito; alguns `@SpringBootTest` / `@WebMvcTest`).

| Tipo | Exemplos | O que cobrem bem |
|---|---|---|
| Unitário de serviço | `AgendaServiceImplTest`, `VotingSessionServiceImplTest`, `VoteServiceImplTest` | Happy path; sessão duplicada; pauta não encontrada |
| Unitário de controller (MockMvc standalone) | `VotoControllerTest`, `VotingSessionControllerImplTest`, … | Status HTTP básicos; validação de CPF em branco |
| Integração com DB | `*IntegrationTest` de Agenda/Vote/Session | Fluxo feliz persistido |
| Slice WebMvc | `VotingUIControllerImplIntegrationTest` | Estrutura JSON SDUI |

### O que está bom

- Há preocupação real com fluxo ponta a ponta (pauta → sessão → votos → resultado)
- SDUI tem testes de estrutura de tela
- Cenário negativo de “sessão já existe” no serviço de sessão
- CPF externo mockado na integração de voto (`@MockitoBean CpfValidationService`) — bom isolamento da dependência

### CR-016 — Lacunas de validação (sem tornar ferramenta X obrigatória)

| | |
|---|---|
| **Classificação** | Medium |
| **Confiança** | Confirmed |

O gap não é “não usar Testcontainers”. O gap é: **poucos testes protegem invariantes e bordas** que o domínio já declara.

| Cenário de negócio | Cobertura observada |
|---|---|
| Voto com sessão fechada/expirada | Não evidenciado |
| Voto duplicado (app + unique) | Não evidenciado |
| Concorrência / conflito de unique | Não evidenciado |
| Elegibilidade falhando em `castVote` | Não aplicável hoje (CR-001); falta após correção |
| Timeout/fallback Feign | Sem teste dedicado |
| Handler `RegraNegocioException` status HTTP | Sem teste do advice |
| Constraints reais no DB | Integrações felizes; profile `test` sem `application-test.yml` |

`VoteServiceImplTest` cobre só registro com sucesso (`DisplayName` vazio). Integrações `@ActiveProfiles("test")` reutilizam o YAML default (Postgres local) — frágil em CI sem banco.

**Caminhos possíveis** (escolha do autor):

- Postgres efêmero via **Testcontainers**
- Perfil `test` com container/compose dedicado
- H2 só se aceitar diferenças de dialeto (unique/tipos)

O objetivo é **reprodutibilidade + invariantes**, não a marca da ferramenta.

### Cenários recomendados (prioridade)

1. Voto duplicado sequencial → 4xx de negócio; uma linha  
2. Duas threads mesmo voto → unique respeitada + resposta mapeada  
3. Sessão expirada → rejeição  
4. Contrato SDUI body → `POST /v1/votos`  
5. Associado inelegível no serviço de voto (após CR-001)  
6. Fallback/circuit breaker → status previsível  

---

## Performance (JMeter)

Artefato: [`relatorio-teste-performance/Teste_votacao.jmx`](https://github.com/HerlonCortez/cooperativa_api/blob/b0aeed49be0a5455878b6e3258c4848257a77e10/relatorio-teste-performance/Teste_votacao.jmx)

| Parâmetro | Valor |
|---|---|
| Threads | 1000 |
| Ramp-up | 10s |
| Loop | 1 |
| Endpoint | `POST /v1/votos` |
| CPF | `${__Random(...)}` |
| `agendaId` | fixo `9` |

Há relatório HTML/JTL versionado (exercício útil). Limitações metodológicas:

### CR-017 — Script de carga sem setup/asserts explícitos

| | |
|---|---|
| **Classificação** | Low |
| **Confiança** | Confirmed |

- Sem assertions JMeter no plano inspecionado  
- Depende de sessão/pauta pré-existente (`agendaId=9`)  
- Não estressa voto duplicado do **mesmo** CPF  
- README cita pasta `performance-tests/`; o path real é `relatorio-teste-performance/`

Números do `statistics.json` histórico **não** são revalidados aqui; evito tratar throughput antigo como capacidade atual.

Para o domínio, carga com CPFs distintos valida sobretudo escrita paralela e `synchronized` global (CR-007), não a unique por associado.

---

## Observabilidade

### CR-018 — Prontidão operacional (proporcional)

| | |
|---|---|
| **Classificação** | Optional |
| **Confiança** | Confirmed (ausência); Context-dependent (necessidade) |

**Presente:** logs SLF4J nos serviços; `show-sql: true` no YAML default.

**Ausente:** Actuator, métricas, tracing distribuído, correlation ID, CI.

Para projeto pessoal/local, isso **não** é defeito. Se a API for compartilhada:

| Sinal útil | Por quê |
|---|---|
| Health (app + DB) | Orquestração / Compose |
| Contador de votos rejeitados (duplicado, sessão fechada) | Saúde do domínio |
| Latência / erros do Feign CPF | Dependência crítica |
| Correlation ID por request | Debug |

Evitar montar stack completa de observabilidade sem necessidade. Actuator health + logs estruturados sem CPF (CR-005) já são um passo sólido.

`GlobalExceptionHandler` não registra log das exceções tratadas — oportunidade pequena de `warn`/`info` com correlator.

---

## DevOps e execução local

### CR-011 — Imagem Docker e fluxo Compose

| | |
|---|---|
| **Classificação** | Medium |
| **Confiança** | Confirmed |

[`Dockerfile`](https://github.com/HerlonCortez/cooperativa_api/blob/b0aeed49be0a5455878b6e3258c4848257a77e10/Dockerfile) copia `target/*.jar` já buildado — `docker-compose up --build` sozinho falha sem `mvn package` prévio. Sem multi-stage, sem USER non-root, sem healthcheck da app (só Postgres no Compose).

**Sugestão proporcional:** multi-stage Maven→JRE; documentar ordem build; healthcheck HTTP quando houver Actuator.

### CI/CD

Ausência de `.github/workflows` é normal em repositório educacional. Um workflow mínimo (`./mvnw test`) vira recomendação de **fase 4** no roadmap, não cobrança atual.

### Configuração

Um único `application.yml` com defaults de desenvolvimento. Separar `dev`/`prod` e remover secrets default em prod são passos de hardening, não pré-requisito do domínio.

---

## Escalabilidade (leitura crítica)

A API é **stateless** em dados de sessão HTTP; estado está no PostgreSQL — bom para réplicas.

Pontos a medir antes de otimizar:

- `synchronized` global em `castVote` (contenção)
- Três counts na apuração
- Latência do user-info no caminho crítico (após CR-001)

Não invento volumes de assembleia. Para dezenas/centenas de votos, o desenho atual é plausível; para picos altos, meça e só então ajuste.

---

## Resumo dos findings deste documento

| ID | Classificação | Confiança |
|---|---|---|
| CR-016 | Medium | Confirmed |
| CR-017 | Low | Confirmed |
| CR-018 | Optional | Context-dependent |
| CR-011 | Medium | Confirmed |
