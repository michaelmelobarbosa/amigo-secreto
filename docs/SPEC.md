# Amigo Secreto — Especificação do Projeto

Documento de referência para o desenvolvimento: escopo, decisões, modelo de domínio, arquitetura, fluxos e plano de implementação.

## 1. Visão geral

Aplicação web para organizar amigo secreto com duas modalidades de uso na tela inicial: **Modo Rápido (sem login)**, com acesso imediato por links com token como já opera em produção, e **Modo Organizador (com conta)** (Fase 3, seção 16), com login do organizador por e-mail e senha para gerenciar múltiplos amigos secretos em um painel centralizado, mantendo os participantes **sem login**. Serve para uso real (família e trabalho) e como projeto de portfólio, com deploy em VPS própria.

**Princípios**

- Simplicidade: poucas telas, nenhuma SPA.
- Privacidade: o resultado do sorteio só aparece para quem tirou. O organizador nunca vê quem tirou quem.
- Flexibilidade sem atrito: participantes não precisam criar conta em nenhum dos dois modos; o organizador escolhe entre criação rápida por link ou conta centralizada.
- Segurança por token e posse: links longos e aleatórios no modo rápido; sessão autenticada e verificação estrita de posse (`404` anti-IDOR) no modo organizador.

## 2. Decisões fechadas

| Tema | Decisão |
| --- | --- |
| Linguagem | Java 25 |
| Framework | Spring Boot enxuto: `webmvc`, `data-jpa`, `validation`, `thymeleaf`, `security`, `actuator`. Adota `spring-boot-starter-security` para login do organizador por e-mail e senha (`DelegatingPasswordEncoder`/BCrypt, rotação de ID no login, `DeferredCsrfToken` sem query string e autorização de `/app/**`), preservando intactas as rotas públicas tokenizadas em `permitAll` com `404` |
| Frontend | Thymeleaf (renderização no servidor) + CSS próprio minimalista. Pico.css e HTMX ficam opcionais e não entraram no MVP. Sem SPA |
| Convites | Participantes continuam **sem login** nos dois modos. No modo rápido há dois tipos de link: o link público de convite do evento (`/join/{inviteCode}`), forma principal de entrada, e o link individual de cada participante (`/p/{accessToken}`), que dá acesso ao resultado. O organizador também pode adicionar pessoas manualmente. Entrega manual (copiar/WhatsApp) e e-mail opcional (fase 2, sem virar login para participantes; seção 15) |
| Recuperação de link | O painel sempre permite copiar o link de cada participante |
| Preparação para e-mail | `LinkBuilder` com `app.base-url` e `DrawCompletedEvent` após o commit desde o MVP. Sem coluna `email`, tabela de notificação, provider ou template no MVP (seção 15) |
| Telefone/WhatsApp | Fora do MVP. WhatsApp Cloud API e SMS são pagos para envio iniciado pelo negócio; Telegram só como ideia futura. O MVP usa o `wa.me` manual |
| Restrições de sorteio | Grupos de exclusão cadastrados pelo admin (casais, famílias, setores) |
| Tipo de sorteio | Ciclo único: ninguém tira quem lhe tirou (sem troca direta) |
| Refazer sorteio | No MVP: refazer (mantém os links) e reabrir para editar |
| Admin | No modo rápido, o organizador sempre participa do sorteio (dois links separados: painel e participante). Na Fase 3 (modo autenticado), o organizador escolhe na criação se participa ou não do sorteio |
| Exclusão de evento | O organizador pode apagar o evento com confirmação. A cascata remove participantes, grupos e `Assignment`; ação irreversível |
| Wishlist | Texto livre por participante, no MVP, editável antes e depois do sorteio |
| Banco | PostgreSQL em dev e produção (Docker Compose). H2 apenas nos testes |
| Migrações | Flyway desde a V1; `spring.jpa.hibernate.ddl-auto=validate`. Não usar `update` no schema real (seção 8) |
| Deploy | Dockerfile multi-stage + Docker Compose (app + Postgres) na VPS, com Caddy em stack de borda compartilhado. **Em produção desde 2026-11-15**; guia em [`DEPLOYMENT.md`](DEPLOYMENT.md) |
| Domínio e HTTPS | **Em produção desde 2026-11-15**: app em `amigo-secreto.barbosalabs.dev` e envio em `mail.barbosalabs.dev` (Brevo), com TLS Let's Encrypt |
| Organização do código | Pacotes por funcionalidade |

### Por que Spring Boot, mesmo sendo "overkill"

Tecnicamente um Javalin resolveria. Spring Boot foi escolhido porque o projeto também é de portfólio e o mercado de backend Java pede Spring. A mitigação é mantê-lo enxuto: poucas dependências, Spring Security restrito às rotas `/app/**`/auth e CSRF, sem SPA nem recursos que o projeto não precisa.

**Trade-offs aceitos:** mais coisas implícitas (auto-configuração, proxies) e jar maior, em troca de ecossistema, documentação e relevância profissional.

## 3. Modelo de domínio

```
Event
 ├─ id: UUID
 ├─ name: String
 ├─ eventDate: LocalDate (opcional)
 ├─ suggestedValue: BigDecimal (opcional)
 ├─ adminToken: String (único)
 ├─ inviteCode: String (único, regenerável)
 ├─ registrationOpen: boolean
 ├─ status: OPEN | DRAWN
 ├─ drawnAt: Instant (nulo até o sorteio)
 ├─ drawCount: int (0 até o primeiro sorteio)
 ├─ createdAt: Instant
 ├─ participants: List<Participant>
 └─ exclusionGroups: List<ExclusionGroup>

Participant
 ├─ id: UUID
 ├─ event: Event
 ├─ name: String
 ├─ accessToken: String (único)
 ├─ wishlist: String (texto livre)
 ├─ organizer: boolean
 └─ firstViewedAt: Instant (nulo até abrir o resultado)

ExclusionGroup
 ├─ id: UUID
 ├─ event: Event
 ├─ label: String (opcional)
 └─ members: Set<Participant>

Assignment
 ├─ id: UUID
 ├─ event: Event
 ├─ giver: Participant
 └─ receiver: Participant
```

> A fase 2 adiciona `Participant.email` (opcional, normalizado) e a tabela `notification`; o MVP não tem e-mail.
> A fase 3 (seção 16, implementada) adiciona `Account` e `AccountToken`, e estende `Event` com `owner` (nullable), `archivedAt` (nullable) e `adminToken` nullable com invariante exclusiva (`owner_id IS NULL` ⇔ `admin_token IS NOT NULL`), permitindo 0 ou 1 participante `organizer = true` em eventos autenticados.
> `Instant` é sempre UTC no banco e no domínio; a conversão para `America/Sao_Paulo` acontece apenas na borda (DTO/template).

**Regras de integridade**

- `(event, giver)` único em `Assignment`: cada pessoa dá a exatamente uma pessoa.
- `(event, receiver)` único em `Assignment`: cada pessoa recebe de exatamente uma pessoa.
- `giver != receiver`.
- Todos dão e recebem exatamente uma vez: cada participante aparece uma vez como `giver` e uma vez como `receiver`.
- Restrições de exclusão são regras rígidas, não preferências: um par proibido nunca pode aparecer no resultado. Não existe sorteio "com peso" no MVP.
- Mínimo para sortear: **3 participantes sem nenhum grupo de exclusão** e **4 participantes quando existe pelo menos um grupo**. Em um ciclo de 3 pessoas todos os três pares são adjacentes; qualquer par proibido torna o sorteio impossível. Com 4 ou mais, o mínimo é condição necessária, não garantia: a viabilidade real é verificada pelo algoritmo.
- Participantes pertencem a um único evento. Um `ExclusionGroup` só contém participantes do mesmo evento. Se a remoção de um participante deixar um grupo com menos de 2 membros, o grupo é apagado.
- Exatamente um participante com `organizer = true` por evento, criado junto com o evento.
- O participante organizador não pode ser removido no MVP; removê-lo quebraria o vínculo entre painel e sorteio.
- Inscrição pelo convite só é aceita com o evento em `OPEN` e `registrationOpen = true`. O sorteio fecha as inscrições automaticamente. Teto de 100 participantes por evento.
- Depois de `DRAWN`, participantes e grupos de exclusão não podem ser alterados. Para mexer neles, o organizador usa "Reabrir e editar" (volta para `OPEN`, apaga os `Assignment` e zera `firstViewedAt`). A wishlist continua editável sempre.

### Tokens

- Gerados com `SecureRandom`, 128 bits ou mais, codificados em Base64 URL-safe.
- `adminToken`, `inviteCode` e `accessToken` são colunas únicas com índice, e distintos entre si: um token de participante ou de convite nunca dá acesso ao painel.
- O `inviteCode` pode ser regenerado pelo organizador. O código antigo deixa de funcionar e os links individuais não mudam.
- Tokens nunca aparecem em logs. Configure o logging para não registrar URLs completas de `/admin/**`, `/join/**` e `/p/**`.

## 4. Serviços e responsabilidades

| Classe | Responsabilidade |
| --- | --- |
| `EventService` | Criar evento (já cria o organizador como participante), consultar por `adminToken`, abrir e fechar inscrições, regenerar `inviteCode`, reabrir o evento (`DRAWN` → `OPEN`, apagando os `Assignment`) e apagar o evento com cascata |
| `ParticipantService` | Adicionar (manualmente ou pelo convite), remover participantes (somente em `OPEN`), respeitar o teto de participantes, atualizar wishlist, registrar primeira visualização |
| `ExclusionGroupService` | Criar e remover grupos de exclusão (somente em `OPEN`), validar que os membros são do evento e que o grupo tem pelo menos 2 pessoas |
| `DrawService` | Validar viabilidade, executar o sorteio com busca em profundidade (backtracking) e fonte de aleatoriedade injetável, persistir `Assignment`, mudar o status para `DRAWN` e fechar as inscrições. Distingue impossibilidade comprovada de limite de busca. Também refaz o sorteio (apaga os `Assignment`, sorteia de novo, incrementa `drawCount`, atualiza `drawnAt` e zera `firstViewedAt`). Tudo em uma transação. Publica `DrawCompletedEvent` **depois do commit**, para a fase 2 notificar sem acoplar o sorteio ao e-mail |
| `InviteService` | Montar o link de convite, os links individuais e o texto para compartilhar no WhatsApp usando o `LinkBuilder`. Na fase 2, envio por e-mail |
| `LinkBuilder` | Montar links absolutos a partir de `app.base-url`: painel, participante, convite e texto de WhatsApp. Não depende do request, para funcionar também no envio assíncrono da fase 2 |
| `TokenGenerator` | Geração dos tokens |

### Controllers

- `EventController` (`/`, `/events`): tela inicial e criação.
- `AdminController` (`/admin/{adminToken}/...`): painel, participantes, grupos, convite, sorteio, refazer e reabrir.
- `JoinController` (`/join/{inviteCode}`): inscrição pública pelo link de convite.
- `ParticipantController` (`/p/{accessToken}`): página do participante e edição da wishlist.

## 5. Algoritmo de sorteio

**Entrada:** lista de participantes e conjunto de pares proibidos.

**Pares proibidos** são derivados dos grupos de exclusão: para cada grupo, todos os pares (A, B) com A ≠ B entre os membros. Guarde em um `Map<UUID, Set<UUID>>` (participante → quem ele não pode tirar). A união de vários grupos funciona naturalmente.

**Procedimento**

1. Pré-validações (cada uma falha com `DrawImpossibleException` e uma razão específica):
   - mínimo de 3 participantes sem restrições; mínimo de 4 se existir pelo menos um grupo de exclusão;
   - cada participante precisa ter pelo menos um alvo permitido;
   - nenhum participante pode estar proibido de tirar todos os outros.
2. Busca em profundidade com retrocesso (backtracking):
   1. escolha como início o participante com menos alvos permitidos (desempate pela ordem recebida);
   2. monte o ciclo posição a posição: o próximo precisa ser um alvo permitido ainda não visitado; o ciclo só pode fechar quando todos tiverem sido visitados;
   3. ordene os candidatos do próximo passo por menos opções restantes (heurística MRV), com desempate aleatório vindo de um `RandomGenerator` injetado;
   4. se um candidato levar a um beco sem saída, desfaça a escolha e tente o próximo;
   5. ao visitar todos, aceite somente se o último puder apontar para o início.
3. Se a busca terminar sem solução, lance `DrawImpossibleException` com a razão `NO_SOLUTION` e uma mensagem que ajude o organizador (por exemplo, quais participantes têm menos opções).
4. Se o orçamento de passos da busca estourar, lance a mesma exceção com a razão `SEARCH_LIMIT`: a mensagem é "não foi possível encontrar um sorteio; tente novamente ou revise as restrições", diferente de "não existe sorteio válido". O orçamento evita travar o servidor em grafos patológicos; para os grupos sociais típicos a busca termina em milissegundos.
5. Persista os `Assignment` e marque o evento como `DRAWN` na mesma transação. O `DrawCompletedEvent` é publicado **depois do commit**, nunca dentro dela.

**Observações**

- **Ciclo único (decidido):** o resultado é uma fila circular: cada um tira o próximo e o último tira o primeiro. Exemplo: Carla → Ana → Diego → Bruno → (volta para Carla). Todos dão e recebem uma vez, ninguém tira a si mesmo e nunca há troca direta (A tira B e B tira A).
- Alternativa futura: permutação sem pontos fixos, que admite trocas diretas e vários círculos pequenos, como opção do evento. A validação contra os pares proibidos permanece igual.
- A busca com retrocesso substitui a tentativa e erro, que tem falha probabilística: com 16 pessoas em dois grupos de 8 mutuamente excludentes, só 1 em cada 6.435 ciclos é válido, e 1.000 tentativas falham em cerca de 86% dos casos. A busca encontra esse caso sem depender de sorte.
- A ordem dos candidatos é aleatorizada com `SecureRandom` em produção para o resultado não ser previsível; a semente é injetável para testes determinísticos.
- O caso geral de ciclo hamiltoniano é NP-completo; por isso a busca tem orçamento de passos. Para os grupos sociais típicos (casais, famílias, setores) ela termina em milissegundos.

### Refazer o sorteio e reabrir o evento

- **Refazer sorteio:** botão no painel, com confirmação ("Todos os resultados atuais serão descartados"). Apaga os `Assignment`, sorteia de novo e mantém `DRAWN`, em uma transação. Os links individuais não mudam: quem abrir depois vê o resultado novo.
- Como alguém pode já ter visto o resultado antigo, a página do participante mostra "Sorteio refeito em dd/mm" quando `drawCount > 1`. O `firstViewedAt` de todos é zerado.
- **Reabrir e editar:** volta o evento para `OPEN`, apaga os `Assignment`, zera `firstViewedAt`, mantém `drawCount` e reabre as inscrições. É o caminho quando alguém desiste ou entra uma pessoa nova. Depois de editar, o organizador sorteia novamente.

## 6. Fluxos e telas

### 6.1 Criar evento

`GET /` mostra o formulário: nome do evento, data (opcional), valor sugerido (opcional) e nome do organizador. `POST /events` cria o evento e o participante organizador, e redireciona para `/admin/{adminToken}`.

> Aviso na tela de sucesso: "Guarde este link. Ele é a única forma de acessar o painel." Mostre também o link do organizador como participante.

A tela de sucesso mostra três links: o painel (`/admin/{adminToken}`), a página do organizador como participante e o link de convite (`/join/{inviteCode}`), com botões de copiar e de compartilhar no WhatsApp.

O organizador pode **baixar os três links em um TXT** ou **enviá-los para um e-mail informado na hora**. O endereço usado nesse envio não é persistido, não vira login e não funciona como recuperação automática. Enquanto não copiar, baixar ou enviar, a tela avisa que sair sem guardar o link do painel significa perder o acesso ao evento.

### 6.2 Painel do organizador (`/admin/{adminToken}`)

- Dados do evento.
- Link de convite em destaque, com copiar, compartilhar no WhatsApp, abrir ou fechar inscrições e regenerar o código.
- Lista de participantes, com para cada um: nome, link individual (botão copiar e botão WhatsApp), indicador "já visualizou" e a ação de remover (enquanto `OPEN`, exceto o organizador).
- Formulário para adicionar participante manualmente.
- Seção "Restrições": lista de grupos de exclusão, com remover, e botão para criar um novo (checkboxes com os participantes).
- Botão "Sortear", que só habilita com 3 participantes sem restrições ou 4 com pelo menos um grupo de exclusão. Mostra erro claro se o sorteio for inviável.
- Depois do sorteio: o painel mostra apenas o status de visualização e os botões "Refazer sorteio" e "Reabrir e editar". **Nunca exibe quem tirou quem.**
- Link de acesso do próprio organizador como participante em destaque.
- Cartão "Seus links" com cópia, download em TXT e envio por e-mail sob demanda; o e-mail não é armazenado e não substitui o token do painel.
- Nomes duplicados são permitidos; o painel sinaliza quando há repetição.
- A wishlist não é exibida no painel do organizador.
- Zona de perigo: "Apagar evento" com confirmação explícita. Remove participantes, grupos e `Assignment` em cascata; ação irreversível.
- No MVP, nenhum e-mail é enviado: os links são copiados ou compartilhados manualmente pelo WhatsApp.

### 6.3 Página do participante (`/p/{accessToken}`)

- Antes do sorteio: mensagem de espera, dados do evento, campo de wishlist editável e ações para guardar o próprio link individual (copiar ou salvar no WhatsApp).
- Depois do sorteio: cortina de privacidade opcional com JS ("Toque para revelar", com opção de ocultar novamente e fallback direto sem JS), exibindo "Você tirou: **Fulano**", a wishlist dele(a) e a própria wishlist editável. Se o sorteio foi refeito, mostra "Sorteio refeito em dd/mm".
- Na primeira abertura após o sorteio, registra `firstViewedAt`. Robôs de prévia de link (WhatsApp, Telegram, Slack etc.) não contam como visualização.

### 6.4 Entrada pelo link de convite (`/join/{inviteCode}`)

1. O organizador cria o evento e recebe o link de convite, com botões de copiar e compartilhar no WhatsApp.
2. A pessoa abre o link e preenche nome e wishlist (opcional).
3. O sistema a cadastra e redireciona para `/p/{accessToken}`, com o aviso: "Guarde este link, é por ele que você vê o resultado."

- Só funciona com o evento em `OPEN` e `registrationOpen = true`. O sorteio fecha as inscrições, e o organizador pode fechá-las antes. Evento sorteado ou fechado mostra "inscrições encerradas".
- Quem abre o convite vê o nome e os dados do evento, nunca a lista de participantes.
- Se o link vazar, o organizador regenera o `inviteCode`. O código antigo para de funcionar e os links individuais continuam válidos.
- Limites: tamanho máximo para nome e wishlist e teto de 100 participantes por evento.
- Os grupos de exclusão continuam sendo cadastrados só pelo organizador, depois que a lista está montada.

### 6.5 Rotas

| Método | Rota | Descrição |
| --- | --- | --- |
| GET | `/` | Formulário de criação |
| POST | `/events` | Cria o evento |
| GET | `/admin/{adminToken}` | Painel |
| POST | `/admin/{adminToken}/participants` | Adiciona participante |
| POST | `/admin/{adminToken}/participants/{id}/delete` | Remove participante |
| POST | `/admin/{adminToken}/exclusions` | Cria grupo de exclusão |
| POST | `/admin/{adminToken}/exclusions/{id}/delete` | Remove grupo |
| POST | `/admin/{adminToken}/draw` | Executa o sorteio |
| POST | `/admin/{adminToken}/redraw` | Refaz o sorteio |
| POST | `/admin/{adminToken}/reopen` | Reabre o evento para edição |
| POST | `/admin/{adminToken}/registration` | Abre ou fecha as inscrições |
| POST | `/admin/{adminToken}/invite/regenerate` | Regenera o `inviteCode` |
| POST | `/admin/{adminToken}/delete` | Apaga o evento e todos os dados (confirmação) |
| GET | `/join/{inviteCode}` | Formulário de inscrição |
| POST | `/join/{inviteCode}` | Cadastra o participante |
| GET | `/p/{accessToken}` | Página do participante |
| POST | `/p/{accessToken}/wishlist` | Atualiza a wishlist |

Use POST para remoções (formulários HTML não têm DELETE) e proteja contra CSRF com um token de sessão próprio (não há Spring Security).

## 7. Segurança e privacidade

- Todo acesso é validado por token. Token inexistente retorna 404 (não 403), para não confirmar a existência. Requisições com `;` no caminho (parâmetros de matriz) também retornam 404 antes do roteamento, evitando discrepâncias entre proxy e Tomcat; e o `/actuator/health` fica isolado em porta de management vinculada a loopback (`127.0.0.1:8081`), fora da porta pública da aplicação (`8080`).
- Os tokens do admin, do convite e dos participantes são distintos. Os dois últimos não dão acesso ao painel.
- Rotas `/p/**`, `/join/**` e `/admin/**` com `Cache-Control: no-store` e `Referrer-Policy: no-referrer`, para o token não vazar para terceiros. Os headers de segurança também cobrem `/` e `/events` (o redirect de criação carrega o token do painel).
- `robots.txt` bloqueia indexação; CSP restritiva (`script-src 'self'`, `frame-ancestors 'none'`); `X-Content-Type-Options`, `X-Frame-Options` e `X-Robots-Tag` nas rotas sensíveis.
- Cookie de sessão `HttpOnly`, `SameSite=Lax` e `Secure` por padrão. O perfil `dev` desativa `Secure` para rodar em HTTP local; produção exige HTTPS.
- O convite é público: limite de tamanho nos campos, teto de participantes por evento e rate limiting por IP em `POST /events` (5/10 min), `POST /join/{inviteCode}` (30/10 min), `draw`/`redraw` (10/h), wishlist (30/10 min), adição/exclusões no painel (40/10 min) e endpoints de e-mail (`links/email` 10/h, `email/resend` 20/h), em memória, com `429` + `Retry-After`. Além disso, cada evento rejeita e-mails duplicados e o envio de e-mails possui teto diário interno (250/dia global, 100/dia por evento). **Validado em produção em 2026-11-15** (e-mail em 2026-11-16), inclusive contra `X-Forwarded-For` forjado. Detalhes e limites em [`SECURITY.md`](SECURITY.md).
- Validação de entrada com Bean Validation e escape automático do Thymeleaf contra XSS. Proteção CSRF com token de sessão próprio em todos os POSTs.
- Apagar evento exige CSRF e confirmação explícita; a operação é irreversível.
- Segredos (senha do banco) em variáveis de ambiente, fora do repositório.
- Como os tokens viajam na URL, não exponha o app em HTTP puro na internet com dados reais. Em produção há HTTPS desde 2026-11-15; em rede local, use o perfil `dev` ou um túnel.
- Disciplina do organizador: o banco guarda os `Assignment` em claro. Quem tem acesso direto ao banco pode ver o resultado. Para uso em família e trabalho isso é aceitável, e vale registrar no README.
- O link do painel é a credencial do organizador. O download e o e-mail dos links carregam aviso explícito para não compartilhar; o endereço digitado para o envio avulso não é persistido.
- O e-mail é apenas canal de entrega: não vira login, não substitui o token e não é exibido em página pública. Endereços são dados pessoais e são apagados junto com o evento. Em produção ele está **ligado e validado desde 2026-11-16**; a chave de produção é restrita a envio.

## 8. Arquitetura e estrutura do projeto

```
src/main/java/.../amigosecreto/
 ├─ event/          Event, EventRepository, EventService, EventController
 ├─ participant/    Participant, ParticipantRepository, ParticipantService, ParticipantController
 ├─ exclusion/      ExclusionGroup, repository, service
 ├─ draw/           Assignment, AssignmentRepository, DrawService, CycleDrawSolver, DrawImpossibleException, DrawCompletedEvent
 ├─ invite/         InviteService
 ├─ admin/          AdminController
 └─ common/         TokenGenerator, LinkBuilder, configuração, tratamento de erros

src/main/resources/
 ├─ db/migration/   V1__init.sql ...
 ├─ templates/      Thymeleaf
 ├─ static/         CSS, JS e imagens locais
 └─ application.yaml, application-test.yaml (perfil de teste)

docs/               documentação pública do projeto
Dockerfile
docker-compose.yml
```

A fase 2 adiciona o pacote `notification/` (`EmailSender`, `NotificationService` e templates de e-mail) sem alterar `draw/`. O `app.base-url` fica em configuração e é obrigatório para gerar links absolutos no painel, no WhatsApp e no futuro e-mail.

**Camadas:** controller (HTTP e view) → service (regras e transação) → repository (Spring Data JPA). Entidades JPA não vão direto para a view quando houver risco de expor dado indevido. Use DTOs ou `record`s para as telas sensíveis, principalmente a do participante.

### Esquema do banco (resumo da V1)

- `event(id, name, event_date, suggested_value, admin_token UNIQUE, invite_code UNIQUE, registration_open, status, drawn_at, draw_count, created_at)`
- `participant(id, event_id FK, name, access_token UNIQUE, wishlist, organizer, first_viewed_at)`
- `exclusion_group(id, event_id FK, label)`
- `exclusion_group_member(group_id FK, participant_id FK, PK(group_id, participant_id))`
- `assignment(id, event_id FK, giver_id FK, receiver_id FK, UNIQUE(event_id, giver_id), UNIQUE(event_id, receiver_id), CHECK(giver_id <> receiver_id))`

Use `ON DELETE CASCADE` a partir de `event`. Remover um participante deve remover também a participação dele nos grupos.

- Fase 2 de e-mail: `participant.email` (nullable, normalizado) e `notification(...)`; não fazem parte da V1.

### Migrações e `ddl-auto`

O schema é versionado com Flyway desde a V1. `spring.jpa.hibernate.ddl-auto=validate`; `update` não é usado. Motivos:

- `update` não é ferramenta de migração: ele adiciona coisas de forma conservadora, mas não renomeia, não remove, não migra dados e não garante que constraints e índices sejam iguais em dev e produção.
- `validate` falha cedo, no boot ou no teste, se a entidade divergir do schema. Isso evita a surpresa de "funciona na minha máquina".
- Cada mudança vira uma migration pequena (`V2__add_participant_email.sql`, `V3__create_notification.sql` etc.). Migration aplicada não é editada; adiciona-se outra.
- Se precisar recriar o banco em desenvolvimento, apague o volume e rode o Flyway de novo. Não troque para `update` "só no dev".
- Os testes rodam as mesmas migrations com `validate` (H2 com `MODE=PostgreSQL` no MVP; Testcontainers se o dialeto começar a divergir).

Isso também deixa a fase 2 barata: `email` e `notification` são migrations novas, não um schema paralelo.

## 9. Testes

**Unitários (prioridade máxima: `DrawService`)**

- ninguém tira a si mesmo;
- nenhuma exclusão é violada;
- todos dão e recebem exatamente uma vez e o resultado forma um único ciclo;
- caso impossível lança `DrawImpossibleException` com a razão correta;
- menos de 3 participantes é rejeitado, e 3 com qualquer grupo de exclusão também;
- 16 participantes em dois grupos de 8 (dois setores/famílias) são sorteados com sucesso — o caso que a tentativa e erro falhava;
- grafo em "bowtie" (5 pessoas, grupos `{A,C}`, `{A,D}`, `{B,C}`, `{B,D}`) é detectado como impossível;
- sorteio determinístico com `Random`/`RandomGenerator` com semente fixa;
- (opcional) teste de propriedade: para grafos aleatórios pequenos, o resultado, quando existe, respeita as invariantes acima.

**Serviço e repositório**

- regras de `OPEN` e `DRAWN` (não editar participantes nem grupos depois do sorteio);
- remoção de participante remove ele dos grupos;
- unicidade dos tokens;
- refazer sorteio: apaga os `Assignment` antigos, mantém os tokens, zera `firstViewedAt` e incrementa `drawCount`;
- reabrir evento: volta para `OPEN`, apaga os `Assignment`, zera `firstViewedAt` e reabre as inscrições;
- apagar evento: remove participantes, grupos e `Assignment` em cascata;
- teto de participantes e regeneração do `inviteCode`.

**Integração (MockMvc)**

- token inválido retorna 404;
- painel do admin não contém os dados de `Assignment`;
- página do participante só mostra o próprio resultado;
- `/join/{inviteCode}` aceita inscrição só com o evento `OPEN` e inscrições abertas, e não exibe a lista de participantes;
- `inviteCode` antigo deixa de funcionar depois de regenerado;
- `LinkBuilder` gera URLs absolutas a partir de `app.base-url`, independente do request;
- `DrawService` publica `DrawCompletedEvent` somente depois do commit e não publica em rollback.

**Banco de testes:** H2 em memória em `application-test.yaml`, com `MODE=PostgreSQL`, rodando as migrations do Flyway e `ddl-auto=validate`. Se as migrações usarem recursos específicos do Postgres, migre os testes de integração para Testcontainers (bom diferencial de portfólio).

## 10. Deploy na VPS

> **Executado em 2026-11-15:** `https://amigo-secreto.barbosalabs.dev` no ar, TLS Let's Encrypt,
> Flyway V1–V3 e backup diário por systemd timer. Guia reproduzível em
> [`DEPLOYMENT.md`](DEPLOYMENT.md).

1. `Dockerfile` multi-stage: build com Maven/JDK, runtime com JRE enxuto, usuário não root.
2. `docker-compose.yml` de produção: serviços `app` e `db` (Postgres com volume persistente). O **Caddy** vive em um stack de borda separado, compartilhado com outras aplicações, e publica 80/443 com HTTPS automático (Let's Encrypt); a app não publica portas e entra na rede externa `edge` como `amigo-app`.
3. Configuração por variáveis de ambiente (`SPRING_DATASOURCE_URL`, usuário, senha, `APP_BASE_URL`) em arquivo `.env` fora do Git.
4. Backup periódico do volume do Postgres (`pg_dump` agendado). Na VPS atual, que **não tem `cron`**, o agendamento é um **systemd timer** (`amigo-secreto-backup.timer`, 03:15, retenção 14 dias).
5. Endpoint de saúde (`/actuator/health`) isolado em porta de management vinculada apenas a loopback (`127.0.0.1:8081`), usado pelo healthcheck interno do Compose e sem exposição na porta da aplicação (`8080`).
6. Domínio e HTTPS **em produção desde 2026-11-15**: app em `amigo-secreto.barbosalabs.dev` e envio em `mail.barbosalabs.dev`, com DKIM/DMARC. A VPS não tem IPv6 global, então só há registro A.
7. Atrás do proxy, configurar `server.forward-headers-strategy=native` (lendo apenas `X-Forwarded-For` e `X-Forwarded-Proto` de proxies internos) para que o esquema (`https`) e o IP real funcionem sem confiar em `Forwarded`, `X-Forwarded-Host` ou `X-Forwarded-Prefix`.

## 11. Fora do MVP (backlog local)

- E-mail transacional (fase 2): link individual após o sorteio/refazer, e-mail opcional, Brevo, domínio/SPF/DKIM/DMARC, retentativas e status de entrega. **Implementado, ligado e validado ponta a ponta em 2026-11-16**; SPF publicado e rate limit dos endpoints de e-mail em produção (validado no mesmo dia). Detalhes na seção 15.
- Telefone/WhatsApp Cloud API/SMS/Telegram como canal automatizado. O MVP mantém o `wa.me` manual; WhatsApp API é paga para mensagens utility iniciadas pelo negócio e SMS é pago.
- Recuperação de link por e-mail e double opt-in (avaliar depois da fase 2).
- Rate limiting por IP em `/events`, `/join` e sorteio, **implementado e validado em produção em 2026-11-15**, com limite diário interno de e-mails adicionado para proteger a cota do provedor. Redis e WAF continuam fora. Detalhes em [`SECURITY.md`](SECURITY.md).
- Permutação com reciprocidade permitida, como opção do evento.
- Expiração automática de eventos antigos (limpeza de dados).
- Domínio próprio e HTTPS: **implementado em 2026-11-15** (`amigo-secreto.barbosalabs.dev`).
- Internacionalização.

## 12. Plano de implementação

1. **Base do projeto:** Spring Initializr, Docker Compose com Postgres, Flyway desde a V1, `ddl-auto=validate`, perfil de teste com H2.
2. **Domínio e persistência:** entidades, repositórios, `TokenGenerator`, `LinkBuilder` com `app.base-url`.
3. **Eventos e participantes:** criação de evento, painel básico, adicionar e remover participantes, links individuais e apagar evento com confirmação.
4. **Link de convite:** `/join/{inviteCode}`, abrir e fechar inscrições, regenerar o código, teto de participantes.
5. **Grupos de exclusão:** modelo, serviço e tela com checkboxes.
6. **Sorteio:** `DrawService` com testes unitários primeiro (incluindo 16 participantes em dois grupos de 8), depois a integração com o painel, incluindo refazer e reabrir. Publica `DrawCompletedEvent` após o commit; o MVP não tem listener.
7. **Página do participante:** resultado, wishlist, registro de visualização, aviso de sorteio refeito.
8. **Acabamento:** CSS próprio, mensagens de erro, estados vazios e página 500.
9. **Segurança:** cabeçalhos, 404 para tokens inválidos, testes de privacidade.
10. **Deploy:** Dockerfile, Compose de produção, proxy, backup.
11. **Portfólio:** README (o que é, como rodar, decisões de arquitetura) e documentação pública.
12. **Fase 2 — e-mail:** coluna `email`, tabela `notification`, listener de `DrawCompletedEvent`, Brevo, conteúdo HTML/texto via `EmailContentBuilder` e testes de entrega (seção 15). **Implementado e em produção.**
13. **Fase 3 — conta de organizador e dashboard multi-evento (implementada):** home em dois modos, login do organizador por e-mail e senha com Spring Security, verificação de e-mail, proteção em 3 camadas contra estouro de cota, dashboard `/app` com múltiplos eventos, arquivamento, edição básica, organizador opcional no sorteio e vínculo de evento rápido existente (seção 16).

## 13. Pontos em aberto

Nenhum ponto de decisão em aberto. O domínio/HTTPS foi aplicado e o deploy está em produção desde
2026-11-15. O ambiente foi endurecido (limites de memória, sessão só por cookie, Caddy com limite), o
e-mail foi ligado/validado, o SPF foi publicado e o rate limit dos endpoints de e-mail entrou em
produção. As pendências restantes são operacionais e ficam no backlog local, fora do repositório
porque contêm dados de infraestrutura. Ver [`DEPLOYMENT.md`](DEPLOYMENT.md) e
[`SECURITY.md`](SECURITY.md).

## 14. Histórico de decisões

- 2026-11-13: sorteio definido como ciclo único com busca em profundidade (backtracking), restrições rígidas e mínimo de 4 participantes quando há grupos de exclusão. Substitui a tentativa e erro com `MAX_ATTEMPTS`; o caso de 16 participantes em dois grupos de 8 passa a ter cobertura de teste.
- 2026-11-13: MVP sem e-mail; entrega manual por copiar/WhatsApp. E-mail fica para a fase 2, opcional e sem virar login; telefone/WhatsApp API/SMS fora do MVP.
- 2026-11-13: preparação para e-mail no MVP: `LinkBuilder` com `app.base-url` e `DrawCompletedEvent` após o commit, sem coluna/provider/tabela de e-mail agora.
- 2026-11-13: Flyway desde a V1 com `ddl-auto=validate`; `update` não é usado.
- 2026-11-13: decisões de MVP confirmadas: organizador participa; apagar evento com confirmação; sem edição de nome de participante; CSRF por token de sessão; H2 nos testes; nomes duplicados permitidos com aviso; wishlist fora do painel; fuso convertido na borda.
- 2026-11-14: fase 2 implementada com Brevo, outbox `notification`, worker com retry/idempotência, e-mail opcional no join e na adição manual, status/reenvio no painel e envio real validado. Dedupe por e-mail continua fora desta versão.
- 2026-11-14: rate limiting por IP decidido para **depois do deploy**, com filtro em memória, janela fixa, sem dependência nova e limites generosos; detalhes em [`SECURITY.md`](SECURITY.md).
- 2026-11-14: mitigação da perda do link do painel: cartão de links com cópia, download em TXT e envio por e-mail sob demanda, mais aviso ao sair sem guardar. Não é login nem recuperação automática; a conta de organizador continua como fase futura.
- 2026-11-15: rate limiting em memória implementado: `OncePerRequestFilter` por IP/categoria, janela fixa, mapa LRU, `429` + `Retry-After` e janela própria de 1 hora para sorteio. Validado em produção no mesmo dia, inclusive contra `X-Forwarded-For` forjado.
- 2026-11-15: deploy endurecido: Postgres de dev em loopback, `mem_limit`/`cpus`, rotação de log, build ARM64 sem QEMU, imagem imutável no GHCR e Caddy desacoplado para um stack de borda externo (rede `edge`).
- 2026-11-15: **deploy real concluído** em `https://amigo-secreto.barbosalabs.dev`: DNS A, firewall de nuvem, stack `edge` com `edge-caddy-1`, imagem pública `2b6e2d4…`, Flyway V1–V3 e backup diário por **systemd timer** (a VPS não tem `cron`). Detalhes em [`DEPLOYMENT.md`](DEPLOYMENT.md).
- 2026-11-15: endurecimento do deploy: `db` com `mem_limit: 512m`/`cpus: "0.5"`, exemplos de `.env` com `BREVO_FROM_NAME="Amigo Secreto"` e `deploy.sh` validando o arquivo, sessão só por cookie (`tracking-modes: cookie`) com teste e Caddy de borda com `mem_limit: 256m`, verificado no runtime.
- 2026-11-16: e-mail real ligado e validado ponta a ponta em produção: chave restrita a envio, `.env` com `EMAIL_ENABLED=true`/`BREVO_SANDBOX=false`, 2 notificações `SENT` (`attempts=1`), painel **Enviado**, zero erros e evento de teste apagado. SPF publicado e rate limit dos endpoints de e-mail em produção no mesmo dia, com validação live (10×403 + 11º 429).
- 2026-11-17: redesign de UI (tema escuro, ícones de presente e tabelas responsivas, além de ajustes nas ações do painel) aplicado e validado em produção no deploy `ded2e4b`, sem migração de schema.
- 2026-11-18: refatoração do frontend para identidade Bento Contemporâneo com cápsulas táteis (tema claro/escuro com alternador no cabeçalho sem flash de carregamento, `@layer` em CSS nativo e contraste WCAG AA, home com proposta de valor, fluxo sequencial no painel com cofre e lista de participantes recolhíveis e cadastro manual independente, cortina de revelação + guarda do próprio link na página do participante, confirmações em `<dialog>` acessível e harmonização visual de e-mails e erro 429).
- 2026-12-01: especificada a Fase 3 (conta de organizador e dashboard multi-evento, seção 16): home remodelada destacando os dois modos (rápido sem login direto em `/events/new` vs. conta com login); login apenas para o organizador por e-mail + senha com `spring-boot-starter-security` (participantes seguem 100% sem login); confirmação obrigatória de e-mail; proteção em 3 camadas contra estouro de cota de e-mail (por conta/tipo: cooldown 60s, 3 em 20 min e 5 em 24h com resposta neutra; por IP em `RateLimitFilter`; sub-teto `EMAIL_AUTH_DAILY_LIMIT=50` em `EmailQuotaGuard`); dashboard `/app` multi-evento com arquivamento, edição básica, opção de organizador não participar do sorteio e vínculo de evento rápido existente (anulando o `adminToken` antigo).
- 2026-12-01: **Fase 3 implementada e verificada na branch `dev`** (Flyway V4–V5, `spring-boot-starter-security`, pacote `account/`, dashboard `/app` e painel `/app/events/{id}`, home em dois modos em `/` + `/events/new`, variáveis `EMAIL_AUTH_DAILY_LIMIT` e `RATE_LIMIT_AUTH_*` integradas ao Compose de produção e 219 testes passando).

## 15. Fase 2 — e-mail (implementado)

Guia operacional detalhado: [`EMAIL.md`](EMAIL.md).

A fase 2 está implementada: o e-mail é um canal **opcional** de entrega do link individual, nunca credencial e nunca obrigatório. O caminho manual (`wa.me` e copiar link) continua funcionando. O envio real depende de `EMAIL_ENABLED=true`, `BREVO_SANDBOX=false` e da API key de produção no ambiente. **Em 2026-11-16 o e-mail foi ligado e validado ponta a ponta**: 2 notificações `SENT`, `attempts=1`, painel **Enviado**, zero erros e evento de teste apagado. A chave de produção é restrita a envio (`GET /v3/account` → 403 é esperado). O SPF foi publicado e verificado, e o rate limit dos endpoints de e-mail (10/h e 20/h) está em produção desde o deploy `6898819`, validado em 2026-11-16.

### O que ficou preparado antes da fase 2

- `LinkBuilder` central com `app.base-url`, gerando links absolutos para painel, participante e convite. Usado pelos botões de copiar/WhatsApp e pelo e-mail.
- `DrawService` publica `DrawCompletedEvent` **após o commit** (não dentro da transação). Na época, o MVP não tinha listener; a fase 2 adicionou o listener de e-mail.
- DTOs nas telas; adicionar `email` e status de entrega depois é aditivo.
- Nenhuma coluna `email`, tabela de notificação, provider ou template no MVP.

### Escopo da fase 2

- `Participant.email` opcional (nullable), normalizado (trim + lowercase); **não é credencial**.
- Formulário de join e adição manual com e-mail opcional.
- Envio do link individual após o sorteio e após refazer; o link não muda, o `drawCount` identifica a nova rodada.
- Tabela `notification` (ou `email_delivery`): participante, `draw_count`, canal, status, tentativas, id do provedor, último erro, enviado em; único por `(participant, draw_count, channel)` para idempotência.
- Envio assíncrono: o `DrawService` publica `DrawCompletedEvent` só depois do commit; o listener grava o outbox numa transação nova (`TransactionTemplate` com `REQUIRES_NEW`) e um worker agendado processa os pendentes. Retentativas não desfazem o sorteio.
- Conteúdo HTML + texto montado por `EmailContentBuilder`, com link absoluto via `LinkBuilder` e HTML escapado; sem pixel de rastreamento.
- Painel mostra status de entrega e botão "reenviar"; o reenvio gera nova chave de idempotência.
- O painel também envia, sob demanda, os três links do organizador para um e-mail digitado na hora. É envio direto (não passa pelo outbox de sorteio), não persiste o endereço e não é recuperação de conta.
- Dedupe por e-mail (melhor esforço, sem bloquear) **não foi implementado nesta versão**: dois participantes com o mesmo e-mail recebem dois avisos. Caixa compartilhada e dois e-mails para a mesma pessoa são limitações conhecidas.
- Sem verificação (double opt-in) na primeira versão. Se a recuperação de link por e-mail virar requisito, adicionar confirmação depois.
- Privacidade/LGPD: coletar apenas o necessário, informar a finalidade, não expor e-mail em página pública, apagar junto com o evento (cascade) e com a remoção do participante, não logar e-mail nem token.

### Provedor e domínio

- Recomendação: **Brevo** no plano grátis (300 e-mails/dia, sem prazo; inclui "Sent with Brevo"). **Resend** tem 3.000/mês mas 100/dia, apertado para 100 participantes + refazer. **SMTP2GO** tem 1.000/mês e 200/dia, mas 25/hora até verificar o domínio. **SES** é centavos, mas exige domínio e liberação de produção. Limites conferidos em nov/2026; revalidar antes de implementar.
- O "domínio" é o **domínio de envio** (From), não necessariamente o da aplicação. Um único domínio resolve os dois: app em `app.exemplo.com` e e-mail em `mail.exemplo.com`, com SPF/DKIM/DMARC no DNS. Não precisa hospedar e-mail.
- O link no e-mail precisa ser público e HTTPS; em produção usa `https://amigo-secreto.barbosalabs.dev`.

### O que não entra

- Telefone como identidade ou canal no MVP. WhatsApp Cloud API é pago para mensagens utility iniciadas pelo negócio (o free tier cobre apenas service messages), exige conta business, número, opt-in, template aprovado e meio de pagamento. Telegram é grátis, mas exige que cada pessoa inicie o bot. SMS é pago. O caminho do MVP continua sendo o `wa.me` manual.

## 16. Fase 3 — conta de organizador e dashboard multi-evento (implementada)

Plano faseado e checklist de implementação: [`PHASE3_PLAN.md`](PHASE3_PLAN.md).

Esta seção especifica os **dois modos explícitos** de criação e gestão de amigo secreto, preservando integralmente o modo rápido atual em produção.

### Princípios e convivência dos dois modos

- **Home em dois modos (`GET /`):** apresenta dois cards/banners comparativos com o mesmo destaque visual, deixando explícita a escolha e as vantagens de cada modalidade:
  1. **Amigo Secreto Rápido (`Sem login`):** para criar um grupo avulso em segundos, sem senha nem cadastro, com acesso por link secreto (`adm_...`). O CTA direciona diretamente para `GET /events/new`, que exibe o formulário limpo de criação rápida (`POST /events` → `/admin/{adminToken}`).
  2. **Conta de Organizador (`Vários eventos e mais controle`):** para organizar múltiplos amigos secretos em um painel único, sem risco de perder links de admin, com arquivamento e edição de eventos. Os CTAs direcionam para `/register` e `/login` (ou diretamente para `/app` quando o organizador já estiver autenticado).
- **Participantes continuam sem login nos dois modos:** a entrada pelo convite (`/join/{inviteCode}`) e a visualização do resultado (`/p/{accessToken}`) não mudam e nunca exigem criação de conta ou senha.
- **Convivência exclusiva por evento:** todo `Event` pertence a exatamente um modo — rápido (`owner_id IS NULL` e `admin_token IS NOT NULL`) ou autenticado (`owner_id IS NOT NULL` e `admin_token IS NULL`). Um evento autenticado nunca é acessível via `/admin/{adminToken}`.

### Modelo de domínio e migrações Flyway

- **`V4__create_account_and_tokens.sql`:**
  - `account(id UUID PK, name VARCHAR(80) NOT NULL, email VARCHAR(254) NOT NULL, password_hash VARCHAR(255) NOT NULL, email_verified_at TIMESTAMP WITH TIME ZONE, created_at TIMESTAMP WITH TIME ZONE NOT NULL, updated_at TIMESTAMP WITH TIME ZONE NOT NULL)` com `CONSTRAINT uk_account_email UNIQUE (email)`.
  - `account_token(id UUID PK, account_id UUID NOT NULL, type VARCHAR(30) NOT NULL, token_hash VARCHAR(64) NOT NULL, expires_at TIMESTAMP WITH TIME ZONE NOT NULL, used_at TIMESTAMP WITH TIME ZONE, created_at TIMESTAMP WITH TIME ZONE NOT NULL)` com `FK (account_id) REFERENCES account(id) ON DELETE CASCADE`, `CONSTRAINT uk_account_token_hash UNIQUE (token_hash)`, `CONSTRAINT ck_account_token_type CHECK (type IN ('EMAIL_VERIFY', 'PASSWORD_RESET'))` e índice `(account_id, type, created_at)`.
- **`V5__add_event_owner_and_archive.sql`:**
  - `event.owner_id UUID` nullable com `FK REFERENCES account(id) ON DELETE CASCADE` e índice `idx_event_owner(owner_id)`.
  - `event.archived_at TIMESTAMP WITH TIME ZONE` nullable.
  - `event.admin_token` alterado para nullable (mantendo unicidade para valores não nulos).
  - `CONSTRAINT ck_event_mode_exclusive CHECK ((owner_id IS NULL AND admin_token IS NOT NULL) OR (owner_id IS NOT NULL AND admin_token IS NULL))`.
- **Invariante de organizador participante:**
  - Evento rápido (`owner_id IS NULL`): exatamente 1 participante com `organizer = true`, criado com o evento e não removível.
  - Evento autenticado (`owner_id IS NOT NULL`): **0 ou 1** participante com `organizer = true`, definido na criação pelo checkbox *"Quero participar do sorteio"* (marcado por padrão; se desmarcado, o organizador gerencia o evento sem entrar no sorteio). Quando presente, o participante organizador continua não removível.

### Regras de conta e autenticação

- **Dependência e arquitetura:** adota `spring-boot-starter-security` (e `spring-security-test` em testes) para autenticação por formulário, `PasswordEncoder` (`DelegatingPasswordEncoder` / BCrypt), rotação de ID de sessão no login (`changeSessionId`), CSRF integrado (sem aceitar `_csrf` na query string) e autorização das rotas `/app/**`. A configuração fica em `common/security/` e as regras de conta no pacote `account/`.
- **Cadastro (`GET/POST /register`):** nome (obrigatório, até 80 chars), e-mail (obrigatório, normalizado `trim + lowercase`, máximo 254 chars, único) e senha (obrigatória, 8 a 128 chars).
- **Confirmação obrigatória de e-mail (`GET /verify-email`, `POST /verify-email/resend`):**
  - Contas recém-criadas nascem com `email_verified_at = null` e não podem acessar `/app`. Ao tentar logar sem confirmar, a tela orienta a confirmação e oferece o reenvio.
  - O token de confirmação tem 128+ bits (`SecureRandom`), é persistido apenas como hash **SHA-256** (64 chars hex) em `account_token`, tem validade de **24 horas** e uso único (`used_at`). Reemitir invalida os tokens anteriores ainda não usados do mesmo tipo.
- **Login (`GET/POST /login`) e Logout (`POST /logout`):**
  - Erro genérico (*"E-mail ou senha inválidos"*) para credenciais incorretas ou conta inexistente (sem enumeração).
  - Logout exclusivamente via `POST` protegido por CSRF.
- **Recuperação de senha (`GET/POST /forgot-password`, `GET/POST /reset-password`):**
  - Sempre exibe resposta neutra (*"Se o e-mail estiver cadastrado e elegível, enviaremos as instruções"*), inclusive quando a conta não existe, não está confirmada ou atingiu o limite de reenvio.
  - Token de reset tem 128+ bits, armazenado apenas como hash **SHA-256**, validade de **30 minutos** e uso único. Redefinir a senha marca o token como usado e invalida demais tokens ativos de reset da conta.
- **Limpeza de contas não confirmadas:** job agendado (`AccountCleanupJob`) remove contas com `email_verified_at IS NULL` criadas há mais de **7 dias**.
- **Minha conta (`/app/account`):** permite alterar o nome de exibição, alterar a senha (exigindo a senha atual) e **excluir a conta** (exigindo confirmação com a senha atual e removendo eventos vinculados em cascata — LGPD).

### Proteção em 3 camadas para cota de e-mail e abuso de autenticação

Para proteger a cota diária do provedor (Brevo, 300/dia) contra cliques repetidos ou abuso em fluxos públicos:

1. **Camada 1 — Limite por conta e tipo (persistido em `account_token`):**
   - **Cooldown:** mínimo de **60 segundos** entre dois envios do mesmo tipo (`EMAIL_VERIFY` ou `PASSWORD_RESET`) para a mesma conta;
   - **Janela curta:** máximo de **3 envios em 20 minutos** por `(account_id, type)`;
   - **Teto diário por conta:** máximo de **5 envios em 24 horas** por `(account_id, type)`.
   - Quando bloqueado nos endpoints públicos (`/forgot-password`, `/verify-email/resend`), o envio é suprimido silenciosamente e a resposta na interface permanece neutra.
2. **Camada 2 — Limite por IP (`RateLimitFilter`):**
   - `POST /register` (`auth-register`): **5 / 1 h**;
   - `POST /verify-email/resend` (`auth-verify-resend`): **5 / 20 min**;
   - `POST /forgot-password` (`auth-password-reset`): **5 / 20 min**;
   - `POST /login` (`auth-login`): **10 / 15 min**;
   - As rotas autenticadas `/app/events/{id}/**` herdam exatamente as mesmas categorias de rate limit de `/admin/{adminToken}/**` (escrita, sorteio/refazer e reenvio de e-mail).
3. **Camada 3 — Sub-teto diário para e-mails de autenticação (`EmailQuotaGuard`):**
   - Novo sub-teto `app.email.auth-daily-limit` (`EMAIL_AUTH_DAILY_LIMIT=50` em UTC), contabilizado dentro do teto global de `250/dia`, garantindo que rajadas de cadastro/reset nunca consumam a cota dos sorteios em andamento.

### Dashboard do organizador (`/app`) e painel gerenciado (`/app/events/{id}`)

- **Listagem multi-evento (`GET /app`):** exibe os eventos do organizador logado separados em **Ativos** (`archivedAt == null`) e **Arquivados** (`archivedAt != null`), mostrando nome, data, status (`Inscrições abertas`, `Inscrições encerradas`, `Sorteio realizado`, `Arquivado`), total de participantes e progresso de visualizações (`X de N`).
- **Teto por conta:** cada conta pode manter até **20 eventos ativos** simultaneamente (eventos arquivados não contam para esse limite, ou contam com teto separado ao desarquivar).
- **Criar evento autenticado (`GET/POST /app/events/new`):** nome, data (opcional), valor sugerido (opcional), checkbox *"Quero participar do sorteio"* (marcado por padrão) e nome de exibição como participante (pré-preenchido com o nome da conta).
- **Painel gerenciado (`/app/events/{id}`):** oferece todas as ações de gestão de convite, participantes, restrições, sorteio, refazer, reabrir, envio/reenvio de e-mail e exclusão do evento, com as diferenças próprias do modo autenticado:
  - **Sem `adminToken` na URL** e **sem o card "Cofre / Guarde o link do painel"** (acesso garantido pela conta);
  - Quando o organizador optar por não participar, o card do link individual do organizador não é exibido;
  - **Editar dados básicos (`POST /app/events/{id}/edit`):** altera nome, data e valor sugerido enquanto o evento não estiver arquivado;
  - **Arquivar e desarquivar (`POST /app/events/{id}/archive`, `POST /app/events/{id}/unarchive`):** arquivar encerra inscrições e bloqueia qualquer mutação no painel (inclusive adicionar/remover participante, restrições, sortear, refazer, reabrir e editar). Participantes que já possuem `/p/{accessToken}` continuam conseguindo visualizar o resultado normalmente;
  - **Vincular evento rápido existente (`POST /app/events/claim`):** permite colar a URL completa ou o token `adm_...` de um evento criado sem login. Dentro de uma transação com `PESSIMISTIC_WRITE` (validando o teto de 20 eventos ativos e que o evento não está vinculado), transfere `owner_id` para a conta autenticada e **anula `admin_token`**, invalidando permanentemente o acesso antigo por `/admin/{adminToken}`.
- **Autorização e privacidade:** todas as rotas `/app/events/{id}/**` verificam posse (`event.owner_id == currentAccount.id`) e respondem **`404`** caso o ID não exista ou pertença a outra conta (anti-IDOR). O painel autenticado continua **nunca** consultando nem exibindo `Assignment`.

### Rotas da Fase 3

| Método | Rota | Descrição |
| --- | --- | --- |
| GET | `/` | Tela inicial comparativa com os dois modos |
| GET | `/events/new` | Formulário dedicado de criação rápida sem login |
| POST | `/events` | Cria evento rápido (inalterado) |
| GET/POST | `/register` | Cadastro de conta de organizador |
| GET | `/verify-email` | Confirma e-mail pelo token |
| POST | `/verify-email/resend` | Reenvia e-mail de confirmação |
| GET/POST | `/login` | Autenticação do organizador |
| POST | `/logout` | Encerra a sessão (CSRF obrigatório) |
| GET/POST | `/forgot-password` | Solicita recuperação de senha |
| GET/POST | `/reset-password` | Redefine senha pelo token |
| GET | `/app` | Dashboard multi-evento do organizador |
| GET/POST | `/app/events/new` | Cria evento vinculado à conta |
| POST | `/app/events/claim` | Vincula evento rápido (`adm_...`) à conta e anula o `adminToken` |
| GET | `/app/events/{id}` | Painel do evento gerenciado |
| POST | `/app/events/{id}/edit` | Edita nome, data e valor sugerido |
| POST | `/app/events/{id}/archive` | Arquiva o evento (somente leitura no painel) |
| POST | `/app/events/{id}/unarchive` | Desarquiva o evento |
| POST | `/app/events/{id}/participants` | Adiciona participante |
| POST | `/app/events/{id}/participants/{participantId}/delete` | Remove participante |
| POST | `/app/events/{id}/participants/{participantId}/email/resend` | Reenvia e-mail do resultado |
| POST | `/app/events/{id}/exclusions` | Cria grupo de exclusão |
| POST | `/app/events/{id}/exclusions/{groupId}/delete` | Remove grupo de exclusão |
| POST | `/app/events/{id}/draw` | Executa o sorteio |
| POST | `/app/events/{id}/redraw` | Refaz o sorteio |
| POST | `/app/events/{id}/reopen` | Reabre o evento |
| POST | `/app/events/{id}/registration` | Abre ou fecha inscrições |
| POST | `/app/events/{id}/invite/regenerate` | Regenera o `inviteCode` |
| POST | `/app/events/{id}/delete` | Apaga o evento em cascata |
| GET | `/app/account` | Configurações da conta |
| POST | `/app/account/profile` | Atualiza nome da conta |
| POST | `/app/account/password` | Altera senha da conta |
| POST | `/app/account/delete` | Exclui a conta e eventos em cascata |
