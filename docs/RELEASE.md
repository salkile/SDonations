# Release process

## 1. Prepare

```bash
mvn clean verify        # 59 tests, JDK 25
```

Both artifacts must exist:

- `target/SDonations-<version>.jar`
- `target/SDonations-<version>-api.jar`

Confirm the plugin descriptor and the bundled resources:

```bash
unzip -p target/SDonations-1.0.1.jar plugin.yml | head -5
unzip -l target/SDonations-1.0.1.jar | grep -E "config.yml|rewards.yml|discord.yml|connectors.yml"
unzip -l target/SDonations-1.0.1-api.jar | grep "api/.*class" | wc -l
```

## 2. Update the changelog

Move the contents of the `Unreleased` section into a date-stamped version heading in `CHANGELOG.md`.

## 3. Checksums

```bash
cd target
sha256sum SDonations-*.jar > SDonations-<version>.sha256
cat SDonations-<version>.sha256
```

## 4. Tag and release

```bash
git add .
git commit -m "release: <version>"
git tag -a v<version> -m "SDonations <version>"
git push origin main --follow-tags
```

Then create the GitHub release from the tag and attach:

- `SDonations-<version>.jar`
- `SDonations-<version>-api.jar`
- `SDonations-<version>.sha256`

Release notes should list: new features, fixed defects, breaking configuration changes (with the
migration steps), and the supported Paper/Java versions.

## 5. After publishing

- Verify the release page shows both jars and the checksum file.
- Download the published plugin jar and check the checksum matches.
- Confirm `plugin.yml` inside the published jar reports the released version.
