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

## Rodando localmente

```bash
gradle build                       # portão completo (precisa de Docker)
gradle test                        # só unitários
gradle :libs:database:integrationTest
gradle detektBaseline              # regenera o baseline (só com revisão)
gradle koverHtmlReport             # relatório em build/reports/kover/html
```
