# Amigo Secreto — contexto do projeto

Aplicação web para organizar amigo secreto em dois modos: modo rápido sem login (acesso por links com token) e conta opcional de organizador com dashboard multi-evento (`/app`); participantes continuam 100% sem login. Serve para uso real (família e trabalho) e como projeto de portfólio, com deploy em VPS própria.

## Documentos que mandam

- [Especificação](docs/SPEC.md) — fonte da verdade de escopo, domínio, arquitetura e segurança. Se o código precisar divergir, atualize a spec na mesma entrega.
- [Desenvolvimento](docs/DEVELOPMENT.md) — arquitetura, convenções, configuração e testes. Em caso de divergência com a spec, a spec vence.
- [Deploy e operação](docs/DEPLOYMENT.md) — topologia, deploy, borda, backup e troubleshooting.
- [E-mail](docs/EMAIL.md) e [Segurança](docs/SECURITY.md) — detalhes dos respectivos subsistemas.

O histórico real de deploys e o backlog operacional ficam em um arquivo local não versionado (dados de infraestrutura). Não copie esses dados para a documentação pública.

## Stack

Java 25 · Spring Boot 4.1.2 (webmvc, data-jpa, validation, thymeleaf, security, actuator) · Flyway · PostgreSQL em dev/prod · H2 só em testes · CSS próprio, sem SPA · sem Lombok.

## Comandos

```powershell
.\mvnw.cmd test
.\mvnw.cmd -Dtest=CycleDrawSolverTest test
.\mvnw.cmd spring-boot:run
.\mvnw.cmd -DskipTests package
```

(Linux/macOS: `./mvnw`.) Rode os testes que tocam o que você mudou antes de dizer que terminou.

## Estrutura

Pacotes por funcionalidade em `br.com.michael.amigosecreto`: `account`, `event`, `participant`, `exclusion`, `draw`, `invite`, `notification`, `email`, `admin`, `common`. Direção única: controller → service → repository. Entidade JPA nunca é modelo de tela.

## Convenções que não se negociam

- **Ids** `UUID`; **tempo** `Instant` em UTC no banco e no domínio; `America/Sao_Paulo` só na borda (DTO/template).
- **Entidades**: `equals`/`hashCode` por `id`, `FetchType.LAZY`, sem `@Data`, sem `toString` com relação bidirecional.
- **DTOs** são `record`; consulta de tela usa projeção/DTO, nunca entidade lazy.
- **Transações** no serviço (`@Transactional`). Toda escrita carrega o `Event` com `PESSIMISTIC_WRITE` e revalida o estado dentro da transação.
- **Schema** é do Flyway. `ddl-auto=validate`. Nunca `update`. Migração aplicada não se edita: crie a próxima versão.
- **Segurança**: token inválido ou evento gerenciado de outra conta (`/app/events/{id}`) → 404 (nunca 403, nunca confirma existência). Nunca logar token/e-mail/PII, nunca ecoar token em erro, nunca expor `Assignment` no painel. CSRF via Spring Security em todo POST (rejeitando `_csrf` na query string) e rotação de ID de sessão no login. `open-in-view=false`.
- **Thymeleaf** escapa por padrão: não use `th:utext` com dado de usuário.
- **Idioma**: identificadores, pacotes e nomes de teste em inglês; comentários, javadoc, mensagens de UI e docs em pt-BR.
- **Dependência nova** só com justificativa na spec. O projeto é de portfólio e precisa continuar enxuto.

## O que já existe

O MVP, o e-mail, o rate limiting e o deploy estão **em produção desde 2026-11-15** (`https://amigo-secreto.barbosalabs.dev`), com e-mail validado em 2026-11-16 e interface renovada em 2026-11-17/18. A **Fase 3** (conta opcional de organizador, `spring-boot-starter-security`, dashboard multi-evento `/app`, arquivamento/edição/vínculo, proteção de cota de e-mail em 3 camadas, home em dois modos e Flyway V4–V5) está **implementada na branch `dev`**. O Caddy é um stack de borda externo. Backlog operacional e dados reais de infraestrutura ficam no arquivo local não versionado. Segurança e limites em `docs/SECURITY.md`; deploy em `docs/DEPLOYMENT.md`.

## Agentes do projeto

- `dominio-jpa` — entidades, repositórios, serviços, Flyway, configuração.
- `web-thymeleaf` — controllers, DTOs de tela, templates, assets.
- `testes` — testes em `src/test/**`.
- `revisor-seguranca` — auditoria de tokens, IDOR, CSRF, headers, privacidade.
- `revisor-spring` — auditoria de JPA, transações, locks, schema.
- `infra-deploy` — POM, Docker, Compose, proxy, deploy.

Ao delegar, passe o recorte exato (fase/arquivos) e diga explicitamente o que **não** deve ser tocado.
