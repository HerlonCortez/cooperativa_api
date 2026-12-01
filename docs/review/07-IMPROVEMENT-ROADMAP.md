# 07 — Roadmap de melhorias

**Commit de referência:** [`b0aeed49`](https://github.com/HerlonCortez/cooperativa_api/commit/b0aeed49be0a5455878b6e3258c4848257a77e10)

Roadmap prático. Complexidade relativa: **Small / Medium / Large**. Sem estimativas de horas.

Comece pelas cinco prioridades de [01-TECHNICAL-REVIEW.md](01-TECHNICAL-REVIEW.md#por-onde-eu-começaria).

---

## Fase 1 — Correção e integridade de regras

### R1.1 — Elegibilidade no registro de voto
- **Findings:** CR-001, CR-024  
- **Objetivo:** Todo voto passa pela mesma política de elegibilidade  
- **Abordagem:** Chamar `CpfValidationService` em `castVote`; mapear falhas/fallback para HTTP estável  
- **Benefício:** Invariante independente do canal SDUI  
- **Dependências:** Nenhuma  
- **Complexidade:** Small  
- **Aceite:** `POST /v1/votos` rejeita inelegível sem usar `/telas`  
- **Validação:** Teste de serviço com mock do client  

### R1.2 — Unificar contrato SDUI / voto
- **Findings:** CR-002, CR-020  
- **Objetivo:** Body da tela de seleção deserializa em `RecordVoteRequestDTO`  
- **Abordagem:** Alinhar chave JSON (`textFieldId` ou `cpf`/`associadoId` + alias)  
- **Benefício:** Fluxo botão → voto funciona sem adaptação ad hoc  
- **Dependências:** Preferível junto com R1.1  
- **Complexidade:** Small  
- **Aceite:** Teste de contrato SDUI→POST `/v1/votos` verde  
- **Validação:** MockMvc/WebTest com body retornado pela UI  

### R1.3 — Conflito de unique → resposta de negócio
- **Findings:** CR-006, CR-003, CR-014  
- **Objetivo:** Violação de unique e regras de estado não viram 500/404 confusos  
- **Abordagem:** Handler `DataIntegrityViolationException`; alinhar status de `RegraNegocioException`; corrigir `super(message)` (CR-004)  
- **Benefício:** Cliente previsível; integridade já existente fica “visível” na API  
- **Complexidade:** Small–Medium  
- **Aceite:** Voto duplicado concorrente → 409/422 de negócio; uma linha no DB  
- **Validação:** Teste paralelo  

### R1.4 — Reduzir CPF em logs
- **Findings:** CR-005  
- **Objetivo:** Minimização de dado pessoal em log  
- **Abordagem:** Remover ou mascarar  
- **Complexidade:** Small  
- **Aceite:** Logs de voto sem CPF completo  

---

## Fase 2 — Arquitetura e manutenibilidade

### R2.1 — DIP nos controllers
- **Findings:** CR-012  
- **Abordagem:** Injetar interfaces de serviço  
- **Complexidade:** Small  

### R2.2 — Documentar política de expiração e resultado parcial
- **Findings:** CR-008, CR-021  
- **Abordagem:** Decisão explícita no README/SYSTEM-DESIGN; só então codificar guard se necessário  
- **Complexidade:** Small  

### R2.3 — Revisar `synchronized`
- **Findings:** CR-007  
- **Abordagem:** Remover lock global após R1.3; medir contenção se houver teste de carga  
- **Complexidade:** Small  

### R2.4 — Enum de voto próximo ao domínio (opcional)
- **Findings:** CR-013 (trade-off)  
- **Complexidade:** Small  
- **Nota:** Não extrair entidades JPA do domínio só por pureza  

---

## Fase 3 — Testes e confiabilidade

### R3.1 — Suite de invariantes
- **Findings:** CR-016, CR-015, CR-022  
- **Abordagem:** Testes de sessão fechada, duplicidade, bordas de tempo; opcionalmente DB efêmero (Testcontainers ou similar)  
- **Complexidade:** Medium  
- **Aceite:** Cenários da seção de validação em [03](03-DATABASE-CONCURRENCY-SECURITY.md) cobertos  

### R3.2 — Testes da integração CPF
- **Findings:** CR-024  
- **Abordagem:** Stub Feign / WireMock / mock do service — fallback e inelegível  
- **Complexidade:** Medium  

### R3.3 — Endurecer script JMeter (opcional)
- **Findings:** CR-017  
- **Abordagem:** Setup de pauta/sessão, asserts de status, cenário de duplicidade  
- **Complexidade:** Medium  

---

## Fase 4 — Prontidão para ambiente compartilhado

### R4.1 — Migrations
- **Findings:** CR-010  
- **Complexidade:** Medium  

### R4.2 — Docker multi-stage + health
- **Findings:** CR-011, CR-018  
- **Complexidade:** Medium  

### R4.3 — Actuator health (+ DB)
- **Findings:** CR-018  
- **Complexidade:** Small  

### R4.4 — CI mínimo `mvn test`
- **Findings:** CR-018  
- **Complexidade:** Small  
- **Nota:** Só se houver valor de feedback automático para o autor  

### R4.5 — Separar configs dev/prod e secrets
- **Complexidade:** Small–Medium  

---

## Fase 5 — Evolução opcional

| Item | Findings | Nota |
|---|---|---|
| Spring Security + papéis | CR-009 | Se API pública |
| `Clock` injetável | CR-023 | Testes de tempo |
| Agregação única de votos | CR-022 | Se placar sob carga importar |
| BOM Cloud alinhado / review deps | CR-025 | Validar build |
| Métricas de domínio / tracing | CR-018 | Sob necessidade real |
| Encerramento manual de sessão | docs RF03 | Só se requisito existir |

---

## Ordem sugerida condensada

`R1.1 → R1.2 → R1.3 → R1.4 → R3.1 → R2.3 → R4.x conforme necessidade de deploy → Fase 5 sob demanda`
