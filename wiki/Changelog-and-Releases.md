# Changelog and Releases

## Where the changelog lives

The full, current changelog is in the repository:
[CHANGELOG.md](https://github.com/salkile/SDonations/blob/main/CHANGELOG.md).

It follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and
[Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## Where releases live

<https://github.com/salkile/SDonations/releases>

Every release attaches:

| File | Purpose |
|---|---|
| `SDonations-<version>.jar` | the plugin — install this |
| `SDonations-<version>-api.jar` | the API for extensions |
| `SDonations-<version>.sha256` | checksums for both jars |

Verify a download:

```bash
sha256sum -c SDonations-1.0.1.sha256
```

## Version policy

| Change | Version bump | Notes |
|---|---|---|
| bug fix, no config change | patch (`1.0.x`) | safe drop-in replacement |
| new feature, new config keys | minor (`1.x.0`) | new keys take defaults; existing values kept |
| API or config format break | major (`2.0.0`) | migration notes are in the release |

The **database schema version** is tracked separately (`schema v6` at the time of writing) and migrates
forward automatically. Never point an older plugin at a newer database — restore a backup instead.

## Upgrading

1. Read the release notes for the version you are installing.
2. Stop the server, back up `plugins/SDonations/`.
3. Replace the jar (never keep two versions in `plugins/`).
4. Start the server and check the console for the schema version and any `Configuration:` warning.

## Releases of 1.0.1

1.0.1 focuses on two things that made the plugin look broken in game:

- the skin renderer now resolves the real texture on offline-mode servers and only emits characters that
  exist in Minecraft's own font;
- the purchase announcement is composed as a properly aligned two-column block instead of an eight-line face
  spliced into a single chat line.

Details, including the seven individual renderer causes, are in the
[changelog](https://github.com/salkile/SDonations/blob/main/CHANGELOG.md).

---

<sub>Developed by tybakk (salkile).</sub>
