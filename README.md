# Amigo Secreto

Aplicação web para organizar amigo secreto em **dois modos**: **modo rápido sem login** (acesso por links que carregam tokens) e **conta opcional de organizador** com dashboard multi-evento (`/app`) — mantendo os participantes 100% sem login em ambos os modos. Feita para uso real (família e trabalho) e como projeto de portfólio, com deploy em VPS própria.

**Status:** em produção em `https://amigo-secreto.barbosalabs.dev` desde 2026-11-15 (e-mail transacional ativo desde 2026-11-16 e interface Bento Contemporâneo em 2026-11-18). A **Fase 3** (conta de organizador, `spring-boot-starter-security`, dashboard multi-evento e home em dois modos) está implementada na branch `dev`. **219 testes** passando.

## Funcionalidades

- **Home em dois modos (`GET /`):** modo rápido sem login (`GET /events/new`) e modo organizador com conta (`/register`, `/login`, `/app`).
- **Modo Rápido:** criação de evento sem cadastro com três links: painel do organizador (`/admin/{adminToken}`), página do organizador como participante e convite.
- **Modo Organizador:** conta por e-mail e senha com confirmação obrigatória de e-mail (`/verify-email`), recuperação de senha (`/forgot-password`, `/reset-password`), dashboard multi-evento (`/app`) para até **20 eventos ativos**, opção de gerenciar sem participar do sorteio, edição de dados básicos, arquivamento/desarquivamento (preservando acesso dos participantes em `/p/{accessToken}`), vínculo de evento rápido existente (anulando o `adminToken` antigo) e página de conta (`/app/account`) com exclusão LGPD em cascata.
- Entrada por convite público (`/join/{inviteCode}`) ou adição manual pelo painel — participantes nunca precisam de login.
- Teto de 100 participantes, com lock no evento para não furar o limite em concorrência.
- Wishlist por participante, editável antes e depois do sorteio.
- Grupos de exclusão (casais, famílias, setores) que nunca podem se tirar.
- Sorteio em **ciclo único**, com busca em profundidade e restrições rígidas.
- Refazer sorteio mantendo os links e avisando quem já tinha visto; reabrir o evento para editar.
- Página do participante mostrando **somente** o próprio resultado e a wishlist de quem tirou.
- Painel que nunca exibe quem tirou quem.
- Apagar evento com confirmação e cascata.
- E-mail opcional por participante: após o sorteio, o link individual é enviado pela API do Brevo, com outbox, retry e status no painel.

## Segurança e privacidade

- **Dois modelos de acesso para o organizador:** no modo rápido, **o link é a credencial** (`adm_` com 128 bits); no modo conta, autenticação por e-mail + senha com `spring-boot-starter-security` (`DelegatingPasswordEncoder`/BCrypt), confirmação obrigatória de e-mail e rotação de ID de sessão no login (`changeSessionId`). Participantes seguem sempre por link individual (`p_`), sem login.
- Tokens públicos de 128 bits com `SecureRandom`, prefixos distintos (`adm_`, `inv_`, `p_`) e índices únicos; tokens de verificação de e-mail e reset de senha armazenados apenas como hash **SHA-256** com validade curta e uso único.
- Token inválido e acesso cruzado a evento gerenciado (`/app/events/{id}`) retornam **404**, sem confirmar existência (anti-IDOR).
- Proteção CSRF do Spring Security em todos os POSTs com `DeferredCsrfToken` (GET sem formulário não aloca sessão) e rejeição explícita de `_csrf` na query string.
- Rate limiting em memória por IP em criação, convite, sorteio, wishlist, endpoints de e-mail e fluxos de autenticação (`POST /register`, `/verify-email/resend`, `/forgot-password`, `/login`, `/app/events/{id}/...`), com `429` + `Retry-After`.
- Proteção em 3 camadas contra estouro de cota de e-mail: travas por conta em banco (`60s` / `3 em 20min` / `5 em 24h`), rate limit por IP e sub-teto diário `EMAIL_AUTH_DAILY_LIMIT=50` dentro do teto global de `250/dia`.
- Cookie de sessão `HttpOnly` + `SameSite=Lax`; `Secure` por padrão. A sessão é **só por cookie**, sem `;jsessionid` na URL.
- Rotas sensíveis com `Cache-Control: no-store`, `Referrer-Policy: no-referrer`, CSP, `X-Frame-Options`, `X-Content-Type-Options` e `X-Robots-Tag`.
- `robots.txt` bloqueia indexação.
- Quem tem acesso direto ao banco vê os `Assignment` em claro. É um risco aceito do MVP.

O modelo de ameaças, os limites e os riscos aceitos estão em [docs/SECURITY.md](docs/SECURITY.md).

## Stack

- **Java 25** + **Spring Boot 4.1.2** (webmvc, data-jpa, validation, thymeleaf, security, actuator)
- **Flyway** desde a V1 (V1–V5); `ddl-auto=validate` (nunca `update`)
- **PostgreSQL** em dev/prod; **H2** apenas nos testes
- Thymeleaf + CSS próprio, sem SPA
- Brevo (API transacional) para e-mail opcional
- Docker multi-stage + Docker Compose (app + Postgres); Caddy de borda externo com HTTPS automático

## Como rodar localmente

Pré-requisitos: **JDK 25** e **Docker** (para o Postgres). No Windows, use `.\mvnw.cmd`; no Linux/macOS, `./mvnw`.

1. Suba o Postgres de desenvolvimento:

   ```bash
   docker compose up -d
   ```

2. Rode a aplicação com o perfil `dev` (cookie sem `Secure`, pois é HTTP local):

   ```powershell
   $env:SPRING_PROFILES_ACTIVE="dev"
   .\mvnw.cmd spring-boot:run
   ```

   Acesse `http://localhost:8080`.

   > No PowerShell, prefira a variável de ambiente a `-Dspring-boot.run.profiles=dev`, que pode ser
   > interpretado como duas opções.

3. Testes (H2 em memória, sem Docker):

   ```powershell
   .\mvnw.cmd test
   ```

4. Build do jar:

   ```powershell
   .\mvnw.cmd -DskipTests package
   ```

Variáveis principais: `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `APP_BASE_URL`, `SESSION_COOKIE_SECURE`, as de e-mail (`EMAIL_ENABLED`, `EMAIL_DAILY_LIMIT`, `EMAIL_EVENT_DAILY_LIMIT`, `EMAIL_AUTH_DAILY_LIMIT`, `BREVO_API_KEY`, `BREVO_FROM_EMAIL`, `BREVO_SANDBOX`) e `RATE_LIMIT_*` (incluindo `RATE_LIMIT_AUTH_*`). No deploy, também `APP_IMAGE`, `APP_TAG` e `EDGE_NETWORK`. Veja [`.env.example`](.env.example) e [`.env.prod.example`](.env.prod.example).

### Habilitar e-mail localmente

O Spring Boot **não lê `.env` sozinho**. Exporte as variáveis na sessão antes de subir o app:

```powershell
$env:EMAIL_ENABLED="true"
$env:BREVO_API_KEY="xkeysib-..."
$env:BREVO_FROM_EMAIL="no-reply@mail.barbosalabs.dev"
$env:BREVO_FROM_NAME="Amigo Secreto"
$env:BREVO_SANDBOX="true"   # valida sem entregar; use false para envio real
$env:EMAIL_WORKER_ENABLED="true"

$env:SPRING_PROFILES_ACTIVE="dev"
.\mvnw.cmd spring-boot:run
```

Em produção, o `docker-compose.prod.yml` passa essas variáveis a partir do `.env` do servidor. Guia completo: [docs/EMAIL.md](docs/EMAIL.md).

## Como o sorteio funciona

O evento tem dois estados: `OPEN` e `DRAWN`.

- **OPEN:** inscrições e edição de participantes/grupos liberadas.
- **DRAWN:** resultados gravados; participantes e grupos ficam bloqueados até “Reabrir e editar”.
- Mínimo para sortear: **3 participantes sem restrições** ou **4 com pelo menos um grupo**.
- O ciclo é único: A tira B, B tira C, ..., o último tira A. Ninguém tira a si mesmo e não existe troca direta.
- O algoritmo é backtracking com heurística MRV, não tentativa e erro. Restrições são regras rígidas.
- Refazer apaga os `Assignment` antigos, incrementa `drawCount`, zera `firstViewedAt` e mantém os links.
- Reabrir volta para `OPEN`, apaga os `Assignment` e limpa `firstViewedAt`.

## Arquitetura

```
src/main/java/br/com/michael/amigosecreto/
├── account/        Account, AccountToken, AccountService, AccountTokenService, AuthController, AccountController
├── event/          Event, EventRepository, EventService, EventController
├── participant/    Participant, ParticipantRepository, ParticipantService, ParticipantController
├── exclusion/      ExclusionGroup, ExclusionGroupService, ExclusionGroupRepository
├── draw/           Assignment, AssignmentRepository, DrawService, CycleDrawSolver
├── invite/         InviteService, JoinController
├── notification/   Notification, NotificationService, EmailQuotaGuard, listener, worker
├── email/          EmailSender, BrevoEmailSender, EmailContentBuilder
├── admin/          AdminController, DashboardController, ManagedEventController, AdminDashboardAssembler
└── common/         tokens, links, segurança (Spring Security + CSRF), headers, rate limit, erros, config
```

A direção é controller → service → repository. Entidades JPA não viram modelo de tela; as telas usam `record`s. Detalhes de código, convenções e testes em [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

## Deploy

O passo a passo está em [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md): imagem ARM64 publicada no GHCR pelo CI, Compose com app + Postgres, healthcheck, Caddy de borda, backup e restore.

```bash
cp .env.prod.example .env
# preencha POSTGRES_*, DOMAIN, APP_IMAGE e APP_TAG (SHA da imagem publicada pelo CI)
APP_TAG=<sha-do-commit> bash scripts/deploy.sh
```

A app não publica portas: entra na rede externa `edge` e o Caddy a alcança em `amigo-app:8080`.

## Decisões e trade-offs

- **Dois modos com participante sempre sem login:** o modo rápido preserva a experiência sem cadastro em que o link é a credencial, enquanto a conta opcional de organizador resolve perda de link e gestão de múltiplos eventos sem impor fricção aos convidados.
- **Spring Boot + Spring Security enxuto:** escolhido por relevância profissional, evitando ainda assim SPA/complexidade desnecessária no frontend; o `spring-boot-starter-security` atua apenas sobre `/app/**`, `/login`, `/register`, `/logout`, CSRF e encoding de senha, mantendo rotas tokenizadas em `permitAll` com resposta `404`.
- **Ciclo único** é fácil de explicar e garante que não há troca direta; o custo é uma busca mais restrita que uma permutação genérica.
- **Restrições rígidas** em vez de pesos: casais nunca se tiram.
- **E-mail na fase 2:** opcional por participante, enviado pela API do Brevo, com outbox, idempotência e retry. O link continua sendo a credencial; e-mail não é login.
- **Flyway desde a V1:** o schema é versionado; não há `ddl-auto=update`.
- **H2 nos testes:** rápido e sem Docker; o deploy valida Postgres.

## Documentação

- [Especificação](docs/SPEC.md) — fonte da verdade de escopo, domínio, fluxos e segurança.
- [Desenvolvimento](docs/DEVELOPMENT.md) — arquitetura, convenções, configuração e testes.
- [Deploy](docs/DEPLOYMENT.md) — VPS, Docker, registry, borda, backup e operação.
- [E-mail](docs/EMAIL.md) — Brevo, domínio, outbox, limites e testes.
- [Segurança](docs/SECURITY.md) — modelo de ameaças, CSRF, headers, rate limiting e riscos aceitos.

O backlog de produto e as pendências operacionais ficam fora do repositório, porque incluem dados reais de infraestrutura.

## Testes

A suíte cobre o solver (incluindo o caso de 16 participantes em dois grupos de 8), entidades/repositórios (Flyway V1–V5 e `ddl-auto=validate`), serviços transacionais, Spring Security/CSRF, headers, 404 anti-IDOR, XSS, fluxo de convite, sorteio/refazer/reabrir (com e sem organizador participante), página do participante, adaptador Brevo, outbox, retry/reenvio, e-mail no fluxo web, download/envio dos links do organizador, rate limiting (incluindo login/auth), cadastro/verificação/reset/exclusão de conta, trava em 3 camadas de cota de e-mail, dashboard `/app`, arquivamento, vínculo de evento rápido e home em dois modos.

```bash
./mvnw test
```
