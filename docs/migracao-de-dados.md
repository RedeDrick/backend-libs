# Migração de dados

`libs/database` aplica mudanças em dados guardados com versão, registro e trava. Índice continua com `ensureIndex`.

## Como funciona

- Cada serviço declara uma lista de `MongoMigration` e chama `MongoMigrationRunner.run()` na partida, depois de criar os índices.
- As versões têm o formato `0001_nome_curto` e rodam em ordem. Uma versão nova não pode ficar antes de uma já aplicada.
- Cada execução fica em `schema_migrations`, com `_id` igual a `serviço/versão`, `checksum`, `appliedAt`, `appliedBy`, `durationMs` e `status`. O serviço entra no `_id` porque os serviços podem dividir o mesmo banco.
- O `checksum` vem do texto `definition`. Mudou o que a migração faz? Crie outra versão. Mudar o texto de uma já iniciada faz o serviço recusar a partida.
- Só uma réplica migra por vez. A trava fica no Mongo (`schema_migration_locks`), e não no Redis, porque o Redis é opcional nos serviços e a trava precisa cair junto com o dado que ela protege. Ela vence sozinha em 60 s se a réplica morrer.
- Os lotes têm 500 documentos, com 50 ms de pausa. O cursor é salvo a cada lote, e uma migração interrompida continua dali.
- Se não há nada para mudar e não há registro, a migração é só anotada, com `alreadyDone: true`. É assim que entra no registro o que foi feito à mão antes.

`MONGO_MIGRATION_MODE`:

| Valor | O que faz |
|---|---|
| `apply` (padrão) | aplica o que falta |
| `validate` | recusa a partida se faltar alguma |
| `dry-run` | escreve no log quantos documentos mudariam e não grava nada |

Com `MongoMigrationMetrics` no `onState`, o Prometheus recebe `valey_mongo_migrations_pending`, `valey_mongo_migration_remaining_documents`, `valey_mongo_migration_duration_seconds` e `valey_mongo_migration_applied_timestamp_seconds`.

## Expandir e depois contrair

Durante uma troca blue-green, a versão antiga e a nova do serviço usam o mesmo banco. Por isso um campo muda em mais de uma publicação. O exemplo é o `publicId` das contas:

1. **Expandir.** Publique o código que grava `publicId` em toda conta nova e que, na leitura, aceita conta sem ele. O índice único é parcial, então quem não tem o campo não atrapalha.
2. **Preencher.** Na mesma publicação ou na seguinte, a migração preenche as contas antigas:

   ```kotlin
   MongoMigration.backfill(
       version = "0002_email_lowercase",
       definition = "email_lowercase = email em minúsculas, nas contas sem o campo",
       collection = "users",
       outdated = Filters.exists("email_lowercase", false),
   ) { user -> Updates.set("email_lowercase", user.getString("email").orEmpty().lowercase()) }
   ```

   `outdated` precisa deixar de valer para o documento depois da mudança. É ele que mostra o que falta e permite repetir um lote sem efeito.
3. **Conferir.** Espere `valey_mongo_migrations_pending` chegar a 0 e a versão antiga sair do ar.
4. **Contrair.** Em outra publicação, tire a leitura do formato antigo e, se for o caso, apague o campo com uma nova migração. Depois disso não há volta para a versão anterior do serviço sem restaurar o backup.

Quando a mudança não é um campo por documento, use `MongoMigration` direto, com `remaining` e `batch`. O `batch` tem que poder repetir.
