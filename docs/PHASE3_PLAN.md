# Fase 3 — Plano de Implementação e Handoff

Documento autocontido de referência para retomar a implementação da **Fase 3 (Conta de Organizador, Spring Security, Dashboard Multi-Evento e Home em Dois Modos)** a partir de qualquer máquina, alinhado com [SPEC.md §16](SPEC.md#16-fase-3--conta-de-organizador-e-dashboard-multi-evento-planejada), [SECURITY.md](SECURITY.md), [EMAIL.md](EMAIL.md) e [DEVELOPMENT.md](DEVELOPMENT.md).

## 1. Estado atual (checkpoint de handoff)

- **Concluído:** alinhamento de produto/arquitetura e atualização das especificações em [SPEC.md](SPEC.md) (§1, §2, §3, §12, §14 e §16), [SECURITY.md](SECURITY.md), [EMAIL.md](EMAIL.md) e [DEVELOPMENT.md](DEVELOPMENT.md).
- **Pendente:** implementação das Fases 1 a 6 abaixo. **Nenhum arquivo em `src/` ou `pom.xml` foi alterado até este checkpoint.**
- **Ponto de retomada:** iniciar pela **Fase 1** abaixo.

## 2. Resumo das decisões fechadas

### Dentro da v1 da Fase 3

- **Dois modos explícitos na Home (`GET /`):**
  - **Modo Rápido (sem login):** mantém integralmente o fluxo atual em produção; o CTA na Home leva diretamente para o formulário dedicado `GET /events/new` (`POST /events` → `/admin/{adminToken}`).
  - **Modo Organizador (com conta):** login apenas para o organizador por **e-mail + senha** usando `spring-boot-starter-security`; CTAs levam para `/register` e `/login` (ou `/app` quando autenticado).
- **Participantes continuam 100% sem login nos dois modos:** entrada via `/join/{inviteCode}` e visualização via `/p/{accessToken}` permanecem inalteradas.
- **Confirmação obrigatória de e-mail:** conta só acessa `/app` após confirmar o e-mail (token 128+ bits armazenado apenas como hash SHA-256, validade 24h, uso único). Contas não confirmadas há mais de **7 dias** são removidas por job agendado (`AccountCleanupJob`).
- **Recuperação de senha:** resposta sempre neutra (anti-enumeração), token SHA-256 com validade de **30 minutos** e uso único; reemitir invalida tokens anteriores do mesmo tipo.
- **Proteção em 3 camadas contra estouro de cota de e-mail (Brevo 300/dia):**
  1. **Por conta e tipo em `account_token`:** cooldown de **60s** entre envios, máximo **3 envios em 20 minutos** e teto de **5 envios em 24 horas** por `(account_id, type)`. Em bloqueio nos fluxos públicos (`/forgot-password`, `/verify-email/resend`), suprime o envio e mantém a resposta neutra.
  2. **Por IP em `RateLimitFilter`:** `POST /register` (`5/1h`), `POST /verify-email/resend` (`5/20min`), `POST /forgot-password` (`5/20min`), `POST /login` (`10/15min`), além de `/app/events/{id}/**` herdando os mesmos tetos das categorias de `/admin/**`.
  3. **Sub-teto diário dedicado em `EmailQuotaGuard`:** `app.email.auth-daily-limit` (`EMAIL_AUTH_DAILY_LIMIT=50` em UTC), contabilizado dentro do teto global de `250/dia`, impedindo que rajadas de cadastro/reset consumam a cota dos sorteios.
- **Dashboard do Organizador (`/app`) e Painel Gerenciado (`/app/events/{id}`):**
  - Listagem de eventos da conta separados em **Ativos** (`archivedAt == null`) e **Arquivados** (`archivedAt != null`), com status, total de participantes e progresso de visualizações (`X de N`).
  - Limite de **20 eventos ativos** por conta.
  - Criação autenticada (`GET/POST /app/events/new`) com checkbox *"Quero participar do sorteio"* (`organizerParticipates`, marcado por padrão; se desmarcado, o organizador gerencia o evento sem participar do sorteio).
  - Painel `/app/events/{id}` sem `adminToken` na URL e sem bloco "Cofre do painel", com **edição de dados básicos** (nome, data, valor sugerido), **arquivar/desarquivar** (evento arquivado fecha inscrições e bloqueia mutações no painel, mas participantes com `/p/{accessToken}` continuam vendo o resultado) e **vincular evento rápido existente** (`POST /app/events/claim`, que transfere a posse e anula o `adminToken` antigo).
  - **Minha conta (`/app/account`):** alterar nome, alterar senha (exigindo senha atual) e excluir conta em cascata (exigindo senha atual — LGPD).

### Fora da v1 (backlog futuro)

- Telefone de participante / link direto `wa.me/{numero}`.
- Aprovação manual de inscrições (sala de espera no `/join`).
- Modo "sigilo estrito" ocultando links `/p/...` no painel do organizador.
- Clonar evento de ano anterior / trava para não repetir o amigo secreto passado.
- Data/hora agendada de revelação (`revealAt`) e login OAuth2 (Google).

## 3. Armadilhas técnicas mapeadas no código atual

1. **`_csrf` em `templates/fragments/common.html`:** hoje `CsrfTokenInterceptor` expõe `${_csrf}` como `String`. Com Spring Security, o atributo de request `_csrf` passa a ser um objeto `CsrfToken` (use `th:name="${_csrf.parameterName}"` e `th:value="${_csrf.token}"`), mantendo `DeferredCsrfToken` (para não alocar sessão em `GET` sem formulário) e um `CsrfTokenRequestHandler` customizado que **rejeite `_csrf` enviado na query string** (preservando [SECURITY.md](SECURITY.md)).
2. **Ordem dos filtros HTTP:** garantir explicitamente `MatrixParameterRejectionFilter` → `SecurityHeadersFilter` → `RateLimitFilter` → Spring Security `FilterChainProxy`, para que caminhos com `;`, headers de segurança e rate limit de `POST /login` executem antes do Spring Security. Desativar os headers padrão duplicados do Spring Security mantendo `SecurityHeadersFilter` como fonte única e estender `isSensitive(...)` (`X-Robots-Tag: noindex, nofollow`) para `/app/`, `/login`, `/register`, `/forgot-password`, `/reset-password` e `/verify-email`.
3. **Contrato `404` vs. redirecionamento `/login`:** rotas públicas/tokenizadas (`/admin/**`, `/join/**`, `/p/**`) devem ficar `permitAll` e continuar respondendo `404` para tokens inválidos (nunca redirecionar para `/login`). Rotas `/app/events/{id}/**` exigem autenticação e devem responder **`404`** tanto para ID inexistente quanto para evento pertencente a outra conta (anti-IDOR).
4. **Compatibilidade Flyway V4/V5 em Postgres 17 e H2 (`MODE=PostgreSQL`):** validar `ALTER TABLE event ALTER COLUMN admin_token DROP NOT NULL` e a constraint `ck_event_mode_exclusive` com `ddl-auto=validate` na suíte H2 logo na Fase 1.
5. **Organizador opcional no sorteio:** hoje `EventService.organizerOf(Event)` assume `organizer = true` obrigatório e `InviteLinks` espera URL do organizador. Introduzir `findOrganizerOf(Event): Optional<Participant>` e tornar o card do link do organizador condicional no painel e no `InviteLinks` quando ele não participa.
6. **Reaproveitamento do painel sem duplicar lógica:** extrair um `AdminDashboardAssembler` compartilhado entre `AdminController` (`/admin/{adminToken}`) e `ManagedEventController` (`/app/events/{id}`) e parametrizar `templates/admin/dashboard.html` (ex.: `actionBasePath` e `managedMode`), garantindo que `Assignment` continue **nunca** sendo consultado nem exposto no painel.

---

## 4. Plano de implementação por fases

> Ao concluir cada fase, rode `.\mvnw.cmd test` (ou `./mvnw test`) e valide todas as asserções novas e existentes antes de avançar.

### Fase 1 — Schema (Flyway V4/V5) e Domínio de Conta

- [ ] Criar `src/main/resources/db/migration/V4__create_account_and_tokens.sql` (`account` e `account_token` com `ON DELETE CASCADE`, `uk_account_email`, `uk_account_token_hash`, `ck_account_token_type` e índice `(account_id, type, created_at)`).
- [ ] Criar `src/main/resources/db/migration/V5__add_event_owner_and_archive.sql` (`owner_id` nullable FK `ON DELETE CASCADE` indexado, `archived_at` nullable, `admin_token` nullable e `ck_event_mode_exclusive`).
- [ ] Criar pacote `account/` com `Account`, `AccountToken`, `AccountTokenType`, `AccountRepository` e `AccountTokenRepository`.
- [ ] Atualizar `Event` (`owner` lazy, `archivedAt`, `adminToken` nullable, `isManaged()`, `isArchived()`, `archive(Instant)`, `unarchive()`, `claimBy(Account)`, `updateDetails(...)`) e `EventRepository` (`findByIdAndOwnerIdForUpdate` com `PESSIMISTIC_WRITE`, `countByOwner_IdAndArchivedAtIsNull`, projeção de resumo para `/app`).
- [ ] Ajustar `EventService` com `findOrganizerOf(Event): Optional<Participant>` mantendo `organizerOf(Event)` para o modo rápido.
- [ ] Adicionar testes de repositório/migração com `ddl-auto=validate` e rodar `.\mvnw.cmd test`.

### Fase 2 — Spring Security, CSRF, Headers e Rate Limit

- [ ] Adicionar `spring-boot-starter-security` e `spring-security-test` (`scope=test`) em `pom.xml`.
- [ ] Criar `common/security/AccountPrincipal`, `AccountUserDetailsService`, `NoQueryStringCsrfTokenRequestHandler` e `SecurityConfig` (`DelegatingPasswordEncoder`, `sessionFixation().changeSessionId()`, `DeferredCsrfToken`, `permitAll` em rotas públicas/tokenizadas, `authenticated()` em `/app/**`, `headers().disable()`).
- [ ] Configurar a ordem explícita dos filtros (`MatrixParameterRejectionFilter` → `SecurityHeadersFilter` → `RateLimitFilter` → Spring Security) e atualizar `SecurityHeadersFilter.isSensitive(...)` com `/app/`, `/login`, `/register`, `/forgot-password`, `/reset-password` e `/verify-email`.
- [ ] Atualizar `templates/fragments/common.html` para o `CsrfToken` do Spring Security e remover `CsrfTokenManager` e `CsrfTokenInterceptor` legados (atualizando `WebConfig` e testes de CSRF).
- [ ] Estender `RateLimitProperties` e `RateLimitFilter` com `auth-register` (5/1h), `auth-verify-resend` (5/20min), `auth-password-reset` (5/20min), `auth-login` (10/15min) e mapeamento de `/app/events/{id}/...` nas categorias existentes.
- [ ] Validar toda a suíte existente + novos testes de filtro/CSRF/404 via `.\mvnw.cmd test`.

### Fase 3 — E-mails de Auth, Proteção de Cota e Fluxos de Conta

- [ ] Estender `EmailProperties` (`authDailyLimit`, padrão `50`) e `EmailQuotaGuard` (`allowAuthSend()`, `recordAuthSend()` dentro do teto global de `250/dia`).
- [ ] Estender `LinkBuilder` (`verifyEmail(token)`, `resetPassword(token)`) e `EmailContentBuilder` (e-mails HTML + texto para verificação e reset, sem logar e-mail ou token).
- [ ] Implementar `AccountTokenService` (`SecureRandom` 128+ bits, hash SHA-256, invalidação de tokens anteriores do mesmo tipo, travas em banco: cooldown `60s`, `3` em `20 min`, `5` em `24h` com `Clock` injetável).
- [ ] Implementar `AccountService` (cadastro, verificação 24h, reenvio, forgot/reset 30 min com resposta neutra, atualização de nome, troca de senha e exclusão de conta em cascata com senha atual) e `AccountCleanupJob` (remove contas não confirmadas > 7 dias).
- [ ] Criar `AuthController` (`/register`, `/verify-email`, `/verify-email/resend`, `/login`, `/forgot-password`, `/reset-password`), `AccountController` (`/app/account/**`) e templates em `templates/auth/` e `templates/app/account.html`.
- [ ] Adicionar testes unitários e MockMvc (cooldown 60s, 3/20min, 5/24h, resposta neutra, sub-teto de 50 não bloqueando sorteios, login bloqueado sem verificação, exclusão em cascata) e rodar `.\mvnw.cmd test`.

### Fase 4 — Dashboard Multi-Evento (`/app`) e Painel Gerenciado (`/app/events/{id}`)

- [ ] Evoluir `EventService`, `ParticipantService`, `ExclusionGroupService`, `DrawService` e `NotificationService` para suportar resolução por `(eventId, ownerId)` com `PESSIMISTIC_WRITE`, bloquear mutações quando `archivedAt != null`, suportar criação autenticada com teto de `20` ativos e `organizerParticipates` (`true`/`false`), `updateManagedDetails`, `archiveManaged`, `unarchiveManaged` e `claimQuickEvent` (anulando `adminToken`).
- [ ] Extrair `AdminDashboardAssembler` compartilhado entre `AdminController` e `ManagedEventController` (`/app/events/{id}/...`), mantendo `Assignment` fora de qualquer DTO do painel.
- [ ] Criar `DashboardController` (`/app`, `/app/events/new`, `/app/events/claim`), `templates/app/dashboard.html`, `templates/app/new-event.html` e adaptar `templates/admin/dashboard.html` para ambos os modos (ocultando "Cofre" e adaptando card do organizador no modo gerenciado).
- [ ] Adicionar testes de serviço e MockMvc (anti-IDOR `404`, organizador fora do sorteio inclusive no `DrawService`, arquivado em somente leitura no painel com `/p/{accessToken}` ativo, `claimQuickEvent` anulando `/admin/{oldToken}` com `404`) e rodar `.\mvnw.cmd test`.

### Fase 5 — Redesign da Home (`/`) em Dois Modos e Navegação

- [ ] Atualizar `EventController`: `GET /` renderiza a nova home comparativa dos 2 modos (ciente do usuário autenticado); `GET /events/new` renderiza o formulário dedicado do modo rápido (`POST /events` retorna para ele em caso de erro de validação).
- [ ] Atualizar `templates/index.html`, criar `templates/events/new.html` (ou equivalente), atualizar `templates/fragments/common.html` (links "Entrar"/"Criar conta" ou "Meus eventos"/"Conta"/POST "Sair") e atualizar `static/css/app.css` mantendo Bento Contemporâneo, tema claro/escuro e WCAG AA.
- [ ] Atualizar e adicionar testes MockMvc para `/`, `/events/new` e `POST /events`, rodando `.\mvnw.cmd test`.

### Fase 6 — Auditoria Final, Verificação End-to-End e Documentação de Deploy

- [ ] Rodar `.\mvnw.cmd test` completo e verificar `ddl-auto=validate` e ausência de N+1 no dashboard.
- [ ] Auditar segurança (IDOR, CSRF sem query string, headers `no-store`/`no-referrer`/`noindex`, logs sem PII/tokens, rotação de sessão, travas de cota).
- [ ] Atualizar `AGENTS.md`, `README.md` e `docs/DEPLOYMENT.md` com novas variáveis de ambiente (`EMAIL_AUTH_DAILY_LIMIT` e limites de rate limit de auth).

---

## 5. Como retomar no outro computador

Após `git pull`, inicie a sessão no outro computador com o prompt abaixo:

> Leia `AGENTS.md`, `docs/SPEC.md` (seção 16), `docs/SECURITY.md` e `docs/PHASE3_PLAN.md`. Vamos retomar a implementação da Fase 3 a partir da **Fase 1** descrita em `docs/PHASE3_PLAN.md` (nenhum código de `src/` ou `pom.xml` foi alterado ainda). Antes de editar, confira o estado atual do repositório e execute a Fase 1 seguindo as convenções do projeto, rodando `.\mvnw.cmd test` ao final.
