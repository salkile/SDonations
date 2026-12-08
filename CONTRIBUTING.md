# Contributing to SDonations

Thanks for wanting to improve SDonations. **Developed by tybakk (salkile)** — contributions from the community
are welcome: bug reports, documentation fixes, new connectors, tests.

This guide is deliberately short. If something here is unclear, that is a documentation bug — open an issue.

## Ways to contribute

| | |
|---|---|
| **Bug report** | use the [bug report form](https://github.com/salkile/SDonations/issues/new/choose) |
| **Feature request** | use the [feature request form](https://github.com/salkile/SDonations/issues/new/choose) |
| **Documentation** | typo, unclear step, wrong example — a PR is enough |
| **Code** | bug fixes first; discuss features in an issue before writing a large PR |
| **Security** | **never** in a public issue — see [SECURITY.md](SECURITY.md) |

## Before you open an issue

Run these and paste the output (redact secrets):

```
/sd version
/sd status
```

Read [Troubleshooting](https://github.com/salkile/SDonations/wiki/Troubleshooting) first — it covers invalid
signatures, missing rewards and missing skins, which are most reports.

When reporting a bug, include:

- SDonations version, Paper version, Java version.
- The provider involved.
- Steps to reproduce.
- The relevant console lines, with secrets and player data removed.
- Whether `/sd simulate` reproduces it without the store (this separates a connector problem from a pipeline
  problem).

## Setting up a development environment

```bash
git clone https://github.com/salkile/SDonations.git
cd SDonations
mvn clean verify
```

Requirements: **JDK 25** and Maven 3.9+. Paper 26.x requires Java 25, and the build targets `--release 25`.

You do not need a Minecraft server to build or to run the tests. If you want to try the plugin in game, use
your own test server — please do not add a server, world files or downloaded jars to the repository.

## Branch and commit conventions

Branches, from `main`:

```
feat/craftingstore-basket-products
fix/skin-cache-invalidation
docs/tebex-renewal-example
```

Commits follow [Conventional Commits](https://www.conventionalcommits.org/):

```
fix(skin): resolve names before uuids on offline-mode servers

The session server answers 204 for a locally derived UUID, so ...
```

Keep the subject under ~72 characters. In the body, explain the **cause** — a reviewer should understand why
the change exists without reading the diff.

One logical change per commit. Do not reformat unrelated files.

## Code style

- Java 25. `var` where it aids readability, records for value types.
- Package-private by default; `public` only for cross-package use and the API.
- No wildcard imports; imports sorted.
- Javadoc on public types: what it does and why, when the reason is not obvious.
- Log through `SdLog` (`debug`/`info`/`warn`/`error`), never `System.out`, and never log a secret —
  use `Crypto.mask`.
- Never block the main thread: I/O on the worker pool, Bukkit state on the main thread
  (`MainThreadExecutor`).
- Comments explain intent, not syntax.

## Testing expectations

- `mvn clean verify` must pass. A PR that breaks the build cannot be merged.
- New behaviour needs a test. Especially anything touching:
  - idempotency (the most expensive class of bug here),
  - signature verification,
  - reward state transitions,
  - the skin pixel pipeline or the announcement layout.
- Prefer asserting data (components, colours, character widths, states) over taking screenshots.
- Do not weaken or delete an existing test to make a change pass. If a test is wrong, say so in the PR and
  explain why.

## Documentation expectations

If your change is visible to a user, update the documentation in the same PR:

| Change | Update |
|---|---|
| new or changed config key | `docs/`, `wiki/Configuration-Guide.md` and the bundled YAML comments |
| new command or permission | `README.md`, `wiki/Commands-and-Permissions.md` |
| provider behaviour | the connector page in `docs/connectors/` and `wiki/` |
| user-visible fix | `CHANGELOG.md` under `Unreleased` |

Documentation must stay truthful. Do not describe features that are not implemented, do not claim support for
a stack we do not have, and do not hide limitations — the CraftingStore refund gap is documented precisely
because hiding it would be worse.

## Pull request process

1. Fork the repository and branch from `main`.
2. Make the change, with tests and documentation.
3. `mvn clean verify` locally.
4. Open the PR using the template. Describe what was wrong, what you changed, how you verified it, and
   **what you could not verify**.
5. Keep the PR focused; split unrelated changes.
6. A maintainer reviews. Expect questions about edge cases — idempotency, concurrency and offline players are
   the usual ones.

Small PRs get merged quickly. Large PRs are welcome if they are discussed first.

## Licensing of contributions

By submitting a pull request you agree that your contribution is licensed under the MIT license of this
project (see [LICENSE](LICENSE)), and that you have the right to submit it. Do not paste code from a project
with an incompatible license.

## Code of conduct

Participation is governed by [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md). Be civil; technical disagreement is
fine, personal attacks are not.
