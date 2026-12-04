# Segurança e privacidade

No modo rápido em produção, o Amigo Secreto não tem login: **o link é a credencial**. Na **Fase 3 ([SPEC.md §16](SPEC.md#16-fase-3--conta-de-organizador-e-dashboard-multi-evento-implementada))**, o organizador também pode optar por conta com e-mail e senha (`spring-boot-starter-security`), mantendo os participantes sem login. Este documento descreve o modelo de ameaças, os controles implementados, os limites conhecidos e os riscos aceitos.

## Modelo de ameaças

| Ativo | Risco | Controle |
| --- | --- | --- |
| Token do painel | vazamento dá controle total do evento | 128 bits, `no-store`, `no-referrer`, sem log de URL |
| Token do participante | vazamento revela o resultado | token individual, 404 para inválido, sem log |
| Convite público | alguém preenche as 100 vagas | rate limit, teto, fechar inscrições, regenerar código |
| Resultado do sorteio | organizador ou terceiro vê pares indevidos | painel nunca renderiza `Assignment`; página só mostra o próprio par |
| E-mail | abuso de cota e reputação do domínio | e-mail opcional, rate limit, chave restrita a envio |
| Infraestrutura | container exposto ou banco acessível | só o Caddy publica portas; banco em rede privada |
| Conta e sessão do organizador | enumeração de contas, brute force, roubo de token de reset/verificação | hash via `DelegatingPasswordEncoder` (BCrypt), respostas neutras, token SHA-256 com validade curta e uso único, rotação de sessão no login |
| Eventos gerenciados `/app/events/{id}` | IDOR entre organizadores diferentes | verificação de posse (`owner_id == currentAccount.id`) retornando `404` |
| Cota de e-mail por fluxos de auth | rajadas de cadastro, reenvio ou reset esgotando o Brevo | limite por conta em banco (60s, 3/20min, 5/24h), rate limit por IP e sub-teto `EMAIL_AUTH_DAILY_LIMIT=50` |

A proteção é para uso real em família/trabalho e abuso casual. Não há defesa contra atacante distribuído, WAF ou comprometimento do host.

## Tokens

- Gerados com `SecureRandom`, 128 bits, Base64 URL-safe e prefixos distintos: `adm_`, `inv_`, `p_`.
- Colunas únicas e indexadas; um token de participante nunca abre o painel.
- Token inexistente responde **404**, nunca 403, para não confirmar existência.
- Tokens nunca aparecem em log, `toString`, mensagem de erro ou query string além do próprio link.
- O `inviteCode` é regenerável; os links individuais não mudam.
- Os tokens ficam em texto claro no banco porque o painel precisa copiá-los. É um risco aceito.

## Autorização e IDOR

Toda busca por ID é escopada pelo evento (`id + eventId`). Nenhum endpoint aceita ID solto. As rotas públicas são resolvidas por token:

- `/admin/{adminToken}` → evento rápido do organizador (`owner_id IS NULL`);
- `/join/{inviteCode}` → evento com inscrições abertas;
- `/p/{accessToken}` → participante e evento correspondentes.

As rotas `/app/events/{id}/**` exigem usuário autenticado com e-mail confirmado e escopam toda consulta/mutação por `(id, owner_id == currentAccount.id)`, retornando **404** caso o evento não exista ou pertença a outra conta. Ao vincular um evento rápido a uma conta (`/app/events/claim`), o `adminToken` antigo é anulado na mesma transação.

O painel nunca recebe `Assignment`. A página do participante recebe apenas o próprio par e a wishlist de quem tirou.

## CSRF e sessão

- **Autenticação e CSRF (`spring-boot-starter-security`):** protege todos os `POST`s da aplicação e gerencia login/logout das contas de organizador em `common/security/SecurityConfig`.
- Todo POST valida o token CSRF, inclusive remoções e ações "inofensivas", e rejeita `_csrf` enviado na query string (`NoQueryStringCsrfTokenRequestHandler`, baseado em `XorCsrfTokenRequestAttributeHandler`).
- A sessão só é criada quando necessário (`DeferredCsrfToken`: `GET` sem formulário, `404`, `HEAD`, downloads e estáticos não alocam sessão). No modo autenticado, o login rotaciona o ID de sessão (`sessionFixation().changeSessionId()`).
- **Página pública com formulário materializa o token antes de renderizar** (`CsrfTokens.materializeBeforeRender` no início do handler de `/p/{token}`, `/admin/{token}` e `/join/{inviteCode}`). Sem isso a sessão seria alocada no meio da renderização, depois de o Tomcat commitar o buffer de 8 KB, e a resposta seria truncada com `Cannot create a session after the response has been committed`. Todo `GET` anônimo que renderiza formulário e pode passar de 8 KB precisa da mesma chamada.
- Senhas de organizador usam `PasswordEncoderFactories.createDelegatingPasswordEncoder()` (BCrypt por padrão).
- As rotas públicas e tokenizadas (`/admin/**`, `/join/**`, `/p/**`) permanecem `permitAll` e respondem **404** para tokens inválidos; apenas `/app/**` exige autenticação e redireciona usuário anônimo para `/login`.
- O gerenciador de sessão do Tomcat limita o total em memória (`maxActiveSessions = 5000`) com timeout de `30m`.
- Cookie `HttpOnly`, `SameSite=Lax` e `Secure` fora do perfil `dev`.
- `server.servlet.session.tracking-modes: cookie` remove o `;jsessionid` da URL.
- O perfil `dev` desativa `Secure` apenas para HTTP local.
- **Ordem explícita dos filtros HTTP:** `SecurityHeadersFilter` (`HIGHEST_PRECEDENCE`) → `MatrixParameterRejectionFilter` (`HIGHEST_PRECEDENCE + 5`) → `RateLimitFilter` (`HIGHEST_PRECEDENCE + 10`) → `FilterChainProxy` do Spring Security, garantindo headers de privacidade mesmo em `404`/`429`, rejeição de `;` no path e rate limit de `POST /login` antes da autenticação. Os headers padrão do Spring Security ficam desabilitados (`headers().disable()`) para evitar duplicação com `SecurityHeadersFilter`.

## Headers, cache e indexação

Todas as respostas (incluindo arquivos estáticos) recebem `Referrer-Policy: no-referrer`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY` e `Permissions-Policy: camera=(), microphone=(), geolocation=()`. Rotas dinâmicas recebem adicionalmente:

- `Cache-Control: no-store` e `Pragma: no-cache`;
- `Content-Security-Policy` restritiva (`script-src 'self'`, `style-src 'self'`, `frame-ancestors 'none'`);
- `X-Robots-Tag: noindex, nofollow` em `/admin/`, `/p/`, `/join/`, `/app`, `/login`, `/register`, `/forgot-password`, `/reset-password` e `/verify-email`;
- `robots.txt` com `Disallow: /`.

`MatrixParameterRejectionFilter` rejeita com `404` qualquer caminho que contenha `;` (parâmetros de matriz), impedindo discrepâncias entre o proxy de borda e o roteamento do Tomcat (como `/actuator;x`). Em seguida, `SecurityHeadersFilter` e `RateLimitFilter` normalizam o caminho em `RequestPaths` (removendo barras repetidas, segmentos `.`/`..` e percent-encoding redundante) antes de classificar a rota.

Se for necessário telemetria no proxy, redija a URI inteira: o token está no **path**, não na query string. Um access log comum gravaria credenciais em disco.

## Rate limiting

Implementado em memória por IP e categoria, em `RateLimitFilter`, com janela fixa, mapa LRU limitado e resposta `429` com `Retry-After`.

| Rota | Categoria | Limite |
| --- | --- | --- |
| `POST /events` | `event-create` | 5 / 10 min |
| `POST /join/{inviteCode}` | `join` | 30 / 10 min |
| `POST /admin/{adminToken}/draw` e `/redraw` | `draw` | 10 / 1 h |
| `POST /admin/{adminToken}/links/email` | `email-links` | 10 / 1 h |
| `POST /admin/{adminToken}/participants/{id}/email/resend` | `email-resend` | 20 / 1 h |
| `POST /admin/{adminToken}/participants` e `/exclusions` | `admin-write` | 40 / 10 min |
| `POST /p/{accessToken}/wishlist` | `wishlist` | 30 / 10 min |
| `POST /register` | `auth-register` | 5 / 1 h |
| `POST /verify-email/resend` | `auth-verify-resend` | 5 / 20 min |
| `POST /forgot-password` | `auth-password-reset` | 5 / 20 min |
| `POST /login` | `auth-login` | 10 / 15 min |
| `POST /app/events/{id}/...` | herda `admin-write`, `draw` e `email-resend` | mesmos tetos de `/admin/**` |

Além dos limites por IP, duas camadas adicionais protegem os e-mails de autenticação:

- **Limite por conta e tipo em banco (`account_token`):** cooldown de **60s** entre envios, máximo **3 envios em 20 minutos** e máximo **5 envios em 24 horas** para confirmação de e-mail e recuperação de senha, mantendo resposta neutra quando suprimido em rotas públicas.
- **Sub-teto diário de autenticação (`EmailQuotaGuard`):** `EMAIL_AUTH_DAILY_LIMIT=50` em UTC, contabilizado dentro do teto global de `250/dia`, evitando que tráfego de cadastro/reset esgote a cota dos sorteios.

Configuração:

```yaml
app:
  rate-limit:
    enabled: ${RATE_LIMIT_ENABLED:true}
    event-create-per-window: ${RATE_LIMIT_EVENT_CREATE:5}
    join-per-window: ${RATE_LIMIT_JOIN:30}
    draw-per-window: ${RATE_LIMIT_DRAW:10}
    wishlist-per-window: ${RATE_LIMIT_WISHLIST:30}
    email-links-per-window: ${RATE_LIMIT_EMAIL_LINKS:10}
    email-resend-per-window: ${RATE_LIMIT_EMAIL_RESEND:20}
    admin-write-per-window: ${RATE_LIMIT_ADMIN_WRITE:40}
    auth-register-per-window: ${RATE_LIMIT_AUTH_REGISTER:5}
    auth-verify-resend-per-window: ${RATE_LIMIT_AUTH_VERIFY_RESEND:5}
    auth-password-reset-per-window: ${RATE_LIMIT_AUTH_PASSWORD_RESET:5}
    auth-login-per-window: ${RATE_LIMIT_AUTH_LOGIN:10}
    window: ${RATE_LIMIT_WINDOW:PT10M}
    draw-window: ${RATE_LIMIT_DRAW_WINDOW:PT1H}
    email-window: ${RATE_LIMIT_EMAIL_WINDOW:PT1H}
    auth-register-window: ${RATE_LIMIT_AUTH_REGISTER_WINDOW:PT1H}
    auth-email-window: ${RATE_LIMIT_AUTH_EMAIL_WINDOW:PT20M}
    auth-login-window: ${RATE_LIMIT_AUTH_LOGIN_WINDOW:PT15M}
    max-keys: ${RATE_LIMIT_MAX_KEYS:10000}
```

Decisões:

- **Filtro na aplicação**, não no Caddy: o módulo de rate limit não faz parte do build padrão do proxy.
- **Chave por IP**, com IPv4 normalizado e IPv6 reduzido a `/64`.
- **IP nunca persistido nem logado**; existe apenas em memória.
- **Limites generosos** para não quebrar família/escritório atrás do mesmo NAT.

### IP real atrás do proxy

A aplicação usa `server.forward-headers-strategy: native` com o `RemoteIpValve` do Tomcat lendo apenas `X-Forwarded-For` e `X-Forwarded-Proto` vindos de proxies internos confiáveis (ignorando `Forwarded`, `X-Forwarded-Host` e `X-Forwarded-Prefix`), enquanto o Caddy sobrescreve `X-Forwarded-For`/`X-Forwarded-Proto` e remove `Forwarded` e `X-Forwarded-Prefix` do cliente. Se o app enxergar o IP do proxy, todos caem no mesmo balde; se confiar em header arbitrário, o limite é contornável.

O app não publica porta: só o Caddy da rede `edge` o alcança. Teste com `X-Forwarded-For`, `Forwarded`, `X-Forwarded-Host` e `X-Forwarded-Prefix` forjados e confirme que o balde e o `Location` dos redirects não mudam.

### Limitações

- Janela fixa permite pico na virada (até 2× o limite).
- Uma instância só; reiniciar o container zera contadores.
- NAT compartilhado divide o balde; por isso os limites são altos.
- Não impede alguém com o convite de preencher vagas lentamente; para isso valem remover participante e regenerar o convite.
- O teto diário interno de e-mails (`EMAIL_DAILY_LIMIT=250` global e `EMAIL_EVENT_DAILY_LIMIT=100` por evento em UTC) protege a cota gratuita do Brevo (300/dia), mas o contador de envios avulsos do painel fica em memória.
- Cada evento tem teto de `50` grupos de exclusão e o algoritmo de sorteio possui orçamento de `1.000.000` passos e deadline de `2s` para evitar contenção prolongada de CPU/lock.
- Redis, WAF, captcha e limite por conta ficam fora desta versão.

## E-mail e privacidade

- E-mail é opcional e não é credencial.
- Endereços são normalizados, únicos por evento, não aparecem em página pública e são apagados em cascata com o evento/participante.
- A API key nunca é logada, ecoada em erro ou versionada.
- A chave de produção é restrita a envio.
- Não há pixel de rastreamento; `removeTrackingPixel` é enviado ao provedor.
- Webhooks e double opt-in ainda não existem.

Detalhes operacionais em [EMAIL.md](EMAIL.md).

## Dados e LGPD

- Coletar apenas o necessário: nome, e-mail opcional do participante, wishlist e resultado; no modo organizador, também nome, e-mail verificado e hash de senha da conta.
- O resultado é dado sensível no contexto da brincadeira: só o participante e quem tem o link veem.
- Apagar o evento remove participantes, grupos, assignments e notificações em cascata. Excluir a conta do organizador apaga todos os seus eventos e tokens em cascata, e contas não confirmadas há mais de 7 dias são removidas automaticamente (`AccountCleanupJob`).
- Tokens de verificação de e-mail e reset de senha são armazenados apenas como hash **SHA-256** (nunca em texto claro).
- Tokens de evento/participante e `Assignment` ficam em claro no banco. Quem tem acesso direto ao banco vê tudo.
- O IP do cliente não é persistido; existe só em memória no rate limit.
- Backups contêm os mesmos dados e precisam da mesma proteção; mantenha cópia off-site criptografada.

## Segurança da infraestrutura

- Nenhum container do projeto publica portas; só o Caddy de borda publica 80/443.
- O Actuator (`/actuator/health`) roda em porta de management separada e vinculada apenas a `127.0.0.1:8081` (não responde na porta `8080` alcançada pelo Caddy).
- O banco fica em rede privada; o app participa da rede privada e da `edge`.
- Firewall de nuvem libera apenas 80, 443 e a porta de administração restrita.
- Docker ignora o `INPUT` do host para portas publicadas; a disciplina é não publicar.
- HSTS com `includeSubDomains` está ativo para o host da aplicação.
- O Caddy é ponto único de falha para todos os sites da borda.
- Usuário no grupo `docker` equivale a root; aceito em operação single-tenant.
- Segredos apenas no `.env` do servidor, com `600`, e fora do Git.
- Backups no mesmo disco não protegem contra perda da VPS.

## Riscos aceitos

- Token em texto claro no banco e na URL (histórico do navegador).
- `Assignment` em claro no banco.
- No modo rápido, sem login e sem recuperação automática de link (mitigado pelo vínculo opcional à conta em `/app/events/claim`).
- Sem hash/expiração nem revogação individual de token de participante/convite.
- Sem log de auditoria para ações do organizador.
- Rate limit em memória, sem distribuição.
- No modo rápido, a sessão anônima não passa por login (no modo conta, há rotação de ID no login via `changeSessionId()`).
- Sem testes de concorrência no Postgres real (a suíte roda em H2).
- Contador diário de envios avulsos de links e sub-teto diário de e-mails de autenticação (`EmailQuotaGuard`) ficam em memória e reiniciam com o container (as travas por conta em `account_token` são persistidas no Postgres).

## Checklist de verificação

```bash
# token inválido
curl -s -o /dev/null -w '%{http_code}\n' "https://<dominio>/admin/adm_naoexiste"   # 404

# headers
curl -sSI "https://<dominio>/p/p_naoexiste" | grep -Ei 'cache-control|referrer|nosniff|x-frame|content-security|x-robots'

# actuator e parâmetros de matriz bloqueados (app + borda)
for p in /actuator /actuator/health '/actuator;x' '/actuator;x/health' '/admin;x/adm_inexistente'; do
  printf '%-28s -> ' "$p"
  curl -sS --path-as-is -o /dev/null -w '%{http_code}\n' "https://<dominio>$p"    # 404
done

# rate limit (CSRF pode responder 403 antes do limite)
for i in $(seq 1 6); do
  curl -s -o /dev/null -w '%{http_code} ' -X POST "https://<dominio>/events"
done
```

Testes automatizados relevantes:

- `SecurityHeadersFilter`/integração (`ForwardedHeadersSecurityIntegrationTest`, `SpringSecurityIntegrationTest`): headers, `noindex`, `404` em tokens/IDs inválidos;
- `SpringSecurityIntegrationTest`: CSRF sem token e com `_csrf` na query string, redirecionamento `/app/**` -> `/login`, rotas públicas `permitAll`;
- `SpringSecurityLoginRateLimitIntegrationTest` e `RateLimitFilterTest`: janela, categoria, IP, IPv6, LRU, `/login` antes do Spring Security e `429`;
- `AuthAndAccountWebIntegrationTest` e `AccountTokenServiceTest`: cadastro, verificação obrigatória, resposta neutra no reset, rotação de sessão no login, travas 60s/3/5 e exclusão em cascata;
- `ManagedEventWebIntegrationTest`: anti-IDOR `404`, arquivamento somente leitura, vínculo de evento rápido anulando `/admin/{oldToken}` e painel sem `Assignment`;
- testes de web (`WebFlowIntegrationTest`, etc.): participante só com o próprio par, XSS escapado.

## Código relacionado

- `common/TokenGenerator`, `common/LinkBuilder`
- `common/security/SecurityConfig`, `common/security/NoQueryStringCsrfTokenRequestHandler`, `common/security/AccountPrincipal`, `common/security/AccountUserDetailsService`, `common/security/CurrentAccountAdvice`
- `common/web/MatrixParameterRejectionFilter`, `common/web/SecurityHeadersFilter`, `common/web/RequestPaths`
- `common/web/RateLimitFilter`, `common/RateLimitProperties`
- `common/web/GlobalExceptionHandler`
- `account/AccountTokenService`, `account/AccountService`, `account/AccountCleanupJob`
- `notification/`, `notification/EmailQuotaGuard` e `email/` para entrega, cota diária e outbox
