# backend-libs
Valey shared Kotlin libraries

Bibliotecas compartilhadas (`com.redevaley.libs`) das APIs da Rede Valey,
publicadas no GitHub Packages com versão imutável `0.1.0-libs.<commit>`.

## Portão de qualidade

`gradle build` é o portão. Ele roda, por módulo:

| Etapa | Ferramenta | Onde configurar |
|---|---|---|
| Testes unitários | `src/test` (kotlin-test) | — |
| Testes de integração | `src/integrationTest` com Testcontainers (MongoDB replica set e Redis reais, imagens por digest). Precisa de Docker. | plugin `redevaley.integration-test` |
| Análise estática | detekt 2 (`config/detekt/detekt.yml` + `detekt-baseline.xml` do módulo). Achados antigos ficam no baseline; achado novo quebra o build. | plugin `redevaley.quality` |
| Cobertura | Kover; o build falha se a cobertura de linhas cair abaixo de `redevaley.coverage.minLine` no `gradle.properties` do módulo. Suba o piso quando adicionar testes. | plugin `redevaley.quality` |

## CI

- `.github/workflows/ci.yml`: roda o portão em todo PR e push no `master`.
- `.github/workflows/libraries.yml`: no `master`, só publica depois do portão passar.
- `.github/workflows/service-ci.yml`: workflow reutilizável usado pelos
  repositórios `backend-<serviço>`. Fixe por SHA:

  ```yaml
  jobs:
    ci:
      uses: RedeDrick/backend-libs/.github/workflows/service-ci.yml@<sha>
  ```
- `.github/workflows/service-image.yml`: workflow reutilizável de publicação.
  Publica só `:sha-<commit>`, faz scan Trivy do digest publicado, assina com
  cosign keyless, verifica com a política do `deploy` e abre/atualiza o PR
  `bot/staging/<api>` no `deploy`. Pré-requisitos e garantias em
  `deploy/docs/publicacao-de-imagens.md`. A identidade do certificado é este
  arquivo; renomeá-lo exige mudar `deploy/policy/signers.yaml` junto.

## Contrato OpenAPI (`libs/openapi-contract`)

Biblioteca só de teste (ADR 010 do `backend`). Cada serviço guarda o próprio
`src/main/resources/openapi/<serviço>.yaml` e um teste de integração que:

1. compara as rotas reais do Ktor (`RouteInventory.of(application)`) com as
   operações do documento (`OpenApiContract.diff`): rota sem documentação ou
   documentação sem rota quebra o build;
2. aplica o padrão (`OpenApiContract.lint`): `/v1`, `operationId`, `security`
   explícita (rota pública com `x-valey-public`), erros 4xx/5xx com `ApiError`,
   `Idempotency-Key` em POST/PATCH (ou `x-valey-idempotency` com o motivo),
   `limit`/`size`/`page`/`offset` com mínimo e máximo, componentes canônicos
   (`valey-components.yaml`) copiados sem mudança;
3. chama toda operação como cliente anônimo (`ContractProbe`) e valida status,
   corpo e `X-Request-ID` da resposta real contra o documento.

```kotlin
integrationTestImplementation("com.redevaley.libs:openapi-contract:$valeyLibrariesVersion")
```

## Códigos de erro (`libs/web`)

Todo erro das APIs tem um código `VLY-<ORIGEM>-<MOTIVO>`, como `VLY-USERS-USER_NOT_FOUND`: a origem é o serviço que
falhou, o motivo é o código estável dele. O catálogo fica em `backend/docs/errors`.

- `respondApiError(status, "users", "USER_NOT_FOUND", …)` monta o código, põe no campo `code` do corpo e no cabeçalho
  `X-Valey-Code`, e grava no log os erros 5xx. O campo `error` continua só com o motivo.
- `valeyStatusFallbacks("users")`, dentro de `install(StatusPages)`, dá código aos erros que o Ktor responde sozinho e
  sem corpo (rota ou método inexistente, tipo de conteúdo errado).
- `%vly`, no `logback.xml`, põe o código na frente de todo aviso e erro do log, com a classe como motivo:
  `[VLY-USERS-SETTINGS_OUTBOX_PUBLISHER]`.

## Migração de dados (`libs/database`)

Toda mudança em dado guardado é uma `MongoMigration` com versão, aplicada na partida do serviço. Como escrever uma:
[docs/migracao-de-dados.md](docs/migracao-de-dados.md).

## Rodando localmente

```bash
gradle build                       # portão completo (precisa de Docker)
gradle test                        # só unitários
gradle :libs:database:integrationTest
gradle detektBaseline              # regenera o baseline (só com revisão)
gradle koverHtmlReport             # relatório em build/reports/kover/html
```
