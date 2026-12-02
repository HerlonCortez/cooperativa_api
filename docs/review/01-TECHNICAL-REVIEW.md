# 01 — Review técnica

**Commit:** [`b0aeed49`](https://github.com/HerlonCortez/cooperativa_api/commit/b0aeed49be0a5455878b6e3258c4848257a77e10)  
**Projeto:** cooperativa_api (Hérlon Cortez)

## Visão geral

A API resolve um domínio claro de assembleia: criar pauta, abrir sessão com duração, registrar voto único por associado e apurar resultado. Há também um fluxo Server-Driven UI (SDUI) para conduzir telas de identificação e escolha de voto.

Stack observada: **Java 21**, **Spring Boot 4.1.1**, Spring Data JPA, PostgreSQL, OpenFeign, Resilience4j, springdoc-openapi, Docker Compose.

A organização em `controller` / `domain` / `infrastructure` já comunica a intenção de separar entrega, regras e adapters. Os detalhes desta review partem desse desenho — não de um “template ideal” de Clean Architecture.

## Decisões de engenharia positivas

- **Unicidade de voto no banco** (`uk_pauta_associado` em `Voto`) — protege a regra “um voto por associado na pauta” além da validação de aplicação.
- **Uma sessão por pauta** (`pauta_id` unique em `SessaoVotacao`).
- **Contratos REST em interfaces** com anotações OpenAPI — facilita leitura da API e documentação Swagger.
- **DTOs de request com Bean Validation** e uso de `record` nas bordas HTTP.
- **`isAberta()` na entidade de sessão** — a noção de janela temporal fica próxima do modelo.
- **Circuit breaker** na validação externa de CPF — preocupação explícita com resiliência.
- **Docker Compose** com healthcheck do Postgres e datasource via variáveis de ambiente.
- **Testes unitários e fluxos felizes de integração** cobrindo pauta, sessão, voto e SDUI.
- **Exercício de carga com JMeter** versionado em `relatorio-teste-performance/`.

## Resumo executivo
```
O núcleo do domínio está compreensível e várias proteções importantes já existem no banco. 
Os maiores ganhos de evolução estão em: 
(1) garantir elegibilidade no caso de uso de voto, não só no SDUI; 
(2) alinhar o contrato do body SDUI com o DTO de voto; 
(3) tratar conflitos de persistência e status HTTP de forma previsível para o cliente; 
(4) reduzir exposição de CPF em logs; 
(5) aprofundar testes de regras negativas e comportamento sob concorrência.
```

Nada disso exige reescrever a aplicação ou introduzir infraestrutura distribuída.

### Por onde eu começaria

Cinco oportunidades com melhor relação impacto de negócio × aprendizado:

1. **CR-001 — Elegibilidade no registro de voto**  
   Hoje `POST /v1/votos` não chama a validação externa. Qualquer cliente que ignore o SDUI registra voto sem checagem de elegibilidade. Proteger o invariante no serviço de voto é o passo mais educativo e de maior impacto.

2. **CR-002 — Contrato SDUI ↔ `RecordVoteRequestDTO`**  
   O body montado pela tela usa a chave `cpf`; o endpoint de voto espera `textFieldId`. Alinhar esse contrato evita quebra silenciosa no fluxo “botão SDUI → POST /v1/votos”.

3. **CR-006 + CR-003/CR-014 — Conflito de unique e resposta HTTP**  
   A constraint já impede duplicidade. Vale mapear `DataIntegrityViolationException` (e revisar status de regra de negócio) para respostas de negócio estáveis, em vez de 500/404 confusos.

4. **CR-005 — CPF em log**  
   Mascarar ou omitir CPF nos logs é mudança pequena e boa disciplina de privacidade.

5. **CR-016 — Cenários negativos e concorrência nos testes**  
   Ampliar testes para sessão fechada, voto duplicado e conflito de unique ensina mais sobre o domínio do que aumentar cobertura por número.

Detalhes de persistência/concorrência/segurança: [03-DATABASE-CONCURRENCY-SECURITY.md](03-DATABASE-CONCURRENCY-SECURITY.md). Arquitetura: [02-ARCHITECTURE-REVIEW.md](02-ARCHITECTURE-REVIEW.md).

---

## Achados — Java, Spring Boot e qualidade

### CR-001 — Validação de elegibilidade ausente no caso de uso de voto

| | |
|---|---|
| **Classificação** | High |
| **Confiança** | Confirmed |
| **SHA** | `b0aeed49be0a5455878b6e3258c4848257a77e10` |

**Contexto atual**

`CpfValidationService` é injetado em `VoteServiceImpl`, mas `castVote` não o utiliza. A validação ocorre apenas no fluxo SDUI (`VotingUIControllerImpl.getScreenSelecion`).

Pontos de entrada observados:

| Entrada | Chama validação CPF? |
|---|---|
| `POST /v1/votos` → `VoteControllerImpl.registrarVoto` → `VoteService.castVote` | Não |
| `POST /v1/telas/selection-vote` → `VotingUIControllerImpl.getScreenSelecion` | Sim |

Evidência:

- [`VoteServiceImpl.java` L23–51](https://github.com/HerlonCortez/cooperativa_api/blob/b0aeed49be0a5455878b6e3258c4848257a77e10/src/main/java/com/cooperativa/voto/api/domain/service/impl/VoteServiceImpl.java#L23-L51)
- [`VotingUIControllerImpl.java` L62–63](https://github.com/HerlonCortez/cooperativa_api/blob/b0aeed49be0a5455878b6e3258c4848257a77e10/src/main/java/com/cooperativa/voto/api/controller/VotingUIControllerImpl.java#L62-L63)

**Impacto**

A elegibilidade fica acoplada a um canal de apresentação. Clientes REST diretos (Postman, outro app, retries) contornam a regra.

**Sugestão**

Chamar `cpfValidationService.validateMemberIsEligibleToVote(cpf)` dentro de `castVote` (ou em um application service único usado por REST e SDUI). O SDUI pode continuar validando cedo para UX, mas a regra de negócio não deve depender disso.

**Trade-off**

Validar no voto adiciona latência/dependência externa ao `POST /v1/votos`. Em compensação, o invariante fica consistente. Fail-closed no circuit breaker (já adotado no fallback) precisa ser consciente — ver CR-024 em [03](03-DATABASE-CONCURRENCY-SECURITY.md).

**Como validar**

Teste de serviço/integração: `castVote` sem passar pelo SDUI deve rejeitar associado inelegível; mock do client externo cobre o cenário.

---

### CR-002 — Possível desalinhamento do contrato SDUI (`cpf` vs `textFieldId`)

| | |
|---|---|
| **Classificação** | High |
| **Confiança** | Confirmed (contrato estático); runtime do cliente móvel não observado |

**Análise Jackson**

`RecordVoteRequestDTO` declara o CPF com `@JsonProperty("textFieldId")` e **não** há `@JsonAlias("cpf")`:

```8:19:src/main/java/com/cooperativa/voto/api/controller/dto/RecordVoteRequestDTO.java
public record RecordVoteRequestDTO(
        @JsonProperty("agendaId")
        @NotNull(message = "O ID da pauta é obrigatório")
        Long agendaId,

        @JsonProperty("textFieldId")
        @NotBlank(message = "O CPF do associado é obrigatório")
        String textFieldId,
        // ...
```

O SDUI monta o body dos botões com a chave `"cpf"`:

```67:71:src/main/java/com/cooperativa/voto/api/controller/VotingUIControllerImpl.java
        var optionYes = new ComponentDTO(
                "Votar SIM",
                urlRecordVote,
                Map.of("agendaId", request.agendaId(), "cpf", request.getCpf(), "vote", OptionVoteEnum.SIM)
        );
```

Com o ObjectMapper padrão do Spring, propriedades JSON desconhecidas são ignoradas e `textFieldId` permaneceria ausente → falha de `@NotBlank` se o cliente reenviar o `body` do SDUI literalmente para `POST /v1/votos`.

Os testes de SDUI verificam `body.vote`, mas **não** assertam que a chave do CPF seja `textFieldId`. O JMeter e os testes de voto usam `textFieldId` corretamente — o que reforça dois contratos coexistindo.

**Impacto**

Fluxo SDUI “seguir URL/body do botão” tende a falhar na votação, enquanto clientes que já conhecem `textFieldId` funcionam.

**Sugestão**

Escolher um contrato e unificar: por exemplo, emitir `"textFieldId"` no SDUI (alinhado ao DTO atual) **ou** aceitar `"cpf"` via `@JsonAlias` / renomear o campo com clareza de API. Preferir nomes de negócio (`cpf` ou `associadoId`) na API pública, se houver liberdade de evolução.

**Como validar**

Teste de contrato: serializar o `body` retornado pela tela de seleção e POST em `/v1/votos` sem transformação manual.

---

### CR-003 — Status HTTP inconsistente para `RegraNegocioException`

| | |
|---|---|
| **Classificação** | Medium |
| **Confiança** | Confirmed |

Em `GlobalExceptionHandler.handleBadRequest`, o DTO usa `"BAD_REQUEST"` / `400`, mas o `ResponseEntity` responde **404**:

[`GlobalExceptionHandler.java` L30–39](https://github.com/HerlonCortez/cooperativa_api/blob/b0aeed49be0a5455878b6e3258c4848257a77e10/src/main/java/com/cooperativa/voto/api/infrastructure/exception/GlobalExceptionHandler.java#L30-L39)

**Impacto prático**

Clientes e monitores que olham só o status HTTP tratam regra de negócio (sessão fechada, voto duplicado) como “recurso inexistente”. Não corrompe dados, mas degrada contrato e observabilidade.

**Semântica possível (discutir com o domínio)**

| Situação | Status comum |
|---|---|
| Payload inválido / campos obrigatórios | **400** ou **422** |
| Pauta/sessão inexistente | **404** |
| Sessão fechada / regra de estado | **409** ou **422** |
| Voto duplicado | **409** (conflito) |

Não há um único “status correto” universal; o importante é **consistência entre body e HTTP** e semântica estável para o consumidor.

**Sugestão**

Corrigir o `ResponseEntity` para refletir o status escolhido (no mínimo alinhar 400↔400). Separar depois exceções de conflito (409) se fizer sentido.

---

### CR-004 — Construtores de exceção de integração descartam a mensagem

| | |
|---|---|
| **Classificação** | Medium |
| **Confiança** | Confirmed |

```3:5:src/main/java/com/cooperativa/voto/api/infrastructure/client/exception/AssociadoNaoAutorizadoException.java
public class AssociadoNaoAutorizadoException extends RuntimeException {
    public AssociadoNaoAutorizadoException(String s) {
    }
}
```

O mesmo padrão existe em `CpfInvalidoException`. O parâmetro não é passado a `super(s)`, então `getMessage()` retorna `null`. O handler monta `ErrorResponseDTO` com `ex.getMessage()`.

**Impacto**

Respostas 403 (e o handler de CPF inválido) podem chegar sem mensagem útil; logs/debug ficam mais pobres. A elegibilidade ainda é barrada (o throw ocorre), mas a experiência de erro e a observabilidade sofrem.

**Sugestão**

`super(s)` (ou `super(message, cause)` quando houver causa).

---

### CR-005 — CPF em log

| | |
|---|---|
| **Classificação** | Medium |
| **Confiança** | Confirmed |

[`VoteServiceImpl.java` L49](https://github.com/HerlonCortez/cooperativa_api/blob/b0aeed49be0a5455878b6e3258c4848257a77e10/src/main/java/com/cooperativa/voto/api/domain/service/impl/VoteServiceImpl.java#L49) concatena o CPF no `log.info`.

**Por que importa**

CPF é dado pessoal. Logs agregados (arquivos, stdout de container, ferramentas de log) ampliam a superfície de exposição. Em projeto local o risco é menor; em qualquer ambiente compartilhado, a disciplina de minimização já vale a pena.

**Sugestão**

Não logar o CPF completo. Preferir omitir, mascarar (ex.: últimos dígitos) ou usar identificador interno não sensível. Evitar também ecoar CPF em mensagens de erro retornadas ao client quando não for necessário.

*(Esta documentação não reproduz valores reais de CPF.)*

---

### CR-012 — Controllers dependendo de implementações concretas

| | |
|---|---|
| **Classificação** | Low |
| **Confiança** | Confirmed |

`AgendaControllerImpl` e `VotingSessionControllerImpl` injetam `AgendaServiceImpl` / `VotingSessionServiceImpl`, enquanto `VoteControllerImpl` e o SDUI usam as interfaces.

**Impacto**

Acoplamento desnecessário à implementação; dificulta trocar o bean em testes ou evoluir o serviço.

**Sugestão**

Injetar as interfaces já existentes. Mudança pequena, alinhada ao que o próprio projeto já faz em outros controllers.

---

### CR-015 — Limites exclusivos de `isAberta()`

| | |
|---|---|
| **Classificação** | Low |
| **Confiança** | Confirmed |

`agora.isAfter(dataAbertura) && agora.isBefore(dataFechamento)` exclui os instantes exatamente iguais às bordas. Um voto no mesmo nanossegundo/segundo de abertura pode ser rejeitado.

**Sugestão**

Se a intenção for janela fechada no início e aberta até o fim (ou o inverso), documentar e ajustar (`!isBefore` / `!isAfter`). Cobrir com teste de borda usando `Clock` injetável (ver CR-023 em [03](03-DATABASE-CONCURRENCY-SECURITY.md)).

---

### CR-019 — Documentação desalinhada da implementação

| | |
|---|---|
| **Classificação** | Medium |
| **Confiança** | Confirmed |

Exemplos: README cita paths SDUI em português e pasta `performance-tests/`; código usa `/v1/telas/voting` e `/selection-vote`, e o JMeter está em `relatorio-teste-performance/`. `SYSTEM-DESIGN.md` descreve validação de CPF no fluxo de voto, o que `castVote` não faz hoje.

**Sugestão**

Atualizar docs quando o comportamento for estabilizado (CR-001/CR-002). Manter README como espelho do que o `main` realmente faz.

---

### CR-020 — Detalhes de UX/contrato no SDUI

| | |
|---|---|
| **Classificação** | Low |
| **Confiança** | Confirmed |

- URL de cancelamento: `baseUrl + "v1/pautas"` (falta `/`)
- Textos concatenados sem espaço (`"Pauta" + titulo`, `"Escolha se voto" + titulo`)

Não quebram o domínio central, mas poluem o contrato SDUI.

---

## API REST — observação rápida

Endpoints verificados: `/v1/pautas`, `/v1/sessoes`, `/v1/votos`, `/v1/telas`. Métodos HTTP e versionamento por path (`/v1`) estão claros. OpenAPI está presente.

Pontos a evoluir com prioridade menor que CR-001/002: handler para erros de Bean Validation no mesmo formato `ErrorResponseDTO`; eventual distinção 409 para conflito de voto.

## Achados de domínio e regras

Além de CR-001 e CR-015:

- **Visibilidade de resultado com sessão aberta** e **agregação em múltiplas queries** — tratados em [03](03-DATABASE-CONCURRENCY-SECURITY.md) (CR-021, CR-022) como discussão de negócio / risco potencial, não como defeito automático.
- **Expiração de sessão** — CR-008 no mesmo documento.

## Resumo priorizado dos findings deste documento

| ID | Classificação | Confiança |
|---|---|---|
| CR-001 | High | Confirmed |
| CR-002 | High | Confirmed (contrato) |
| CR-003 | Medium | Confirmed |
| CR-004 | Medium | Confirmed |
| CR-005 | Medium | Confirmed |
| CR-012 | Low | Confirmed |
| CR-015 | Low | Confirmed |
| CR-019 | Medium | Confirmed |
| CR-020 | Low | Confirmed |

Findings de concorrência, segurança, testes e arquitetura detalhada: documentos [02](02-ARCHITECTURE-REVIEW.md), [03](03-DATABASE-CONCURRENCY-SECURITY.md) e [04](04-TESTING-PERFORMANCE-OBSERVABILITY.md).
