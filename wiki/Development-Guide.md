# Development Guide

How to build SDonations, understand its structure and contribute.

## Requirements

| | |
|---|---|
| JDK | **25** (the build targets `--release 25`) |
| Maven | 3.9+ |
| Optional | a Paper 26.3 test server, only if you want to run the plugin |

## Build

```bash
git clone https://github.com/salkile/SDonations.git
cd SDonations
mvn clean verify
```

`verify` runs the full test suite. A green build produces:

- `target/SDonations-<version>.jar` — the plugin
- `target/SDonations-<version>-api.jar` — API only class set for extensions

Target a different Paper drop without touching the pom:

```bash
mvn clean verify -Dpaper.version=26.2.build.134-stable
```

## Project structure

```
src/main/java/com/salkile/sdonations/
├── api/            the public surface (this is what the API jar contains)
│   ├── model/      Transaction, Product, statuses, kinds
│   ├── event/      TransactionEvent.{Received,Completed,Failed,Reversed}
│   ├── provider/   StoreConnector, WebhookRequest, ConnectorResult
│   ├── reward/     RewardType, RewardContext
│   ├── announce/   AnnouncementService
│   └── skin/       SkinRenderer
├── provider/       the three connectors (CentralCart, Tebex, CraftingStore)
├── transaction/    processor, queues, recovery
├── reward/         rule selection, engine, revocation, command runner
├── announce/       templates, filters, layout, simulation
├── skin/           sources, decoding, 8x8 composer, cache
├── discord/        embed building, delivery queue, backoff
├── webhook/        HTTP server, routing, signature guards
├── storage/        SQLite, schema migrations, queries
├── config/         loaders and typed settings
├── platform/       Bukkit glue (players, scheduling, console)
├── command/        /sd
└── util/           logging, JSON, crypto, placeholders, YAML helpers
```

Design rules worth knowing before you change something:

- `api/` never imports from the implementation packages. It can grow only in a backwards-compatible way.
- Bukkit types stay in `platform/`, `command/`, `announce/`, `reward/` (runner) and the plugin class. The
  transaction, provider and storage layers are plain Java and are unit tested without a server.
- Everything asynchronous captures an immutable configuration snapshot; a `/sd reload` never mutates a
  running policy halfway.

## Tests

```bash
mvn test                       # unit tests
mvn test -Dtest=FaceComposerTest
```

The suite is deliberately focused rather than exhaustive:

| Area | What is covered |
|---|---|
| Connectors | signature schemes, event mapping, field extraction |
| Rewards | rule selection, placeholder expansion, pipeline states |
| Storage | schema creation, migrations, idempotency |
| Skin | face coordinates, HD scaling, overlay, glyph safety, cache behaviour |
| Announcements | filters, layout alignment, template composition |
| Simulation | isolation from storage, rewards and Discord |

Skin and announcement rendering are asserted as data (components, colours, character widths), so a layout
regression fails the build instead of being noticed in game.

## Coding conventions

- Java 25, `var` where it helps readability, records for value types.
- Package-private by default; `public` only for the API and cross-package needs.
- No wildcard imports. Imports sorted, `java.*` last.
- Javadoc on public API types: what it does, and *why* when the reason is not obvious.
- Log through `SdLog`: `debug` for diagnostics, `info` for state changes, `warn` for operator-fixable
  problems, `error` for failures that need code changes. **Never** log a secret; use `Crypto.mask`.
- Threading: never block the main thread. I/O goes to the worker pool; Bukkit state is read on the main
  thread (`MainThreadExecutor`).
- Comments explain intent, not syntax.

## Branch and commit conventions

- Branch from `main`: `feat/short-name`, `fix/short-name`, `docs/short-name`.
- Commits follow Conventional Commits: `feat(scope): …`, `fix(scope): …`, `docs: …`, `test: …`,
  `chore: …`. The body explains the *cause*, not just the change.
- One logical change per commit; keep the build green in every commit.

## Pull requests

1. Fork, branch, implement.
2. `mvn clean verify` must pass.
3. Add or update tests for behaviour you changed — especially anything touching idempotency or the reward
   pipeline.
4. Update the documentation in the same PR (`README.md`, `docs/`, and `wiki/` when the Wiki is affected).
5. Describe: what was wrong, what you changed, how you verified it, and what you could not verify.

See [CONTRIBUTING.md](https://github.com/salkile/SDonations/blob/main/CONTRIBUTING.md) for the full process.

## Versioning

Semantic versioning. `1.0.x` is a patch (bug fixes, no configuration changes required), `1.x.0` adds features
and configuration keys, `2.0.0` may break the API or the configuration format. The schema version in
`SqliteStorage.SCHEMA_VERSION` is independent and only ever increases.

---

<sub>Developed by tybakk (salkile).</sub>
