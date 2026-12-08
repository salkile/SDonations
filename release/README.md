# Release artefacts

This folder holds the **release notes** for the current version. The JARs are not committed to the repository:
they are build artefacts, produced by `mvn clean verify` and attached to every
[GitHub release](https://github.com/salkile/SDonations/releases) together with their SHA-256 checksums.

To build them yourself:

```bash
mvn clean verify
sha256sum target/SDonations-*.jar
```
