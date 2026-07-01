# db/backup — Postgres dumps (carry live data between machines)

`db/seed/` gives every laptop the same *baseline* data. Use **this** folder to carry a
specific machine's *live* data (e.g. hazards created during a demo) to another machine.

```
make db-dump      # pg_dump the running postgres → db/backup/safepath.dump  (commit it)
make db-restore   # restore db/backup/safepath.dump into the running postgres
```

- `db-dump` is a full snapshot (schema + rows) of the `safepath` database.
- Commit the dump if you want teammates to get your exact live data on their machine.
- For the clean/baseline state, prefer the committed `db/seed/` CSVs instead.

Dumps can be large/binary — only commit intentionally.
