# Third-party notices

SDonations is distributed under the MIT license (see [LICENSE](LICENSE)). It bundles or depends on the
following third-party components, each under its own license. Their notices are preserved here.

## Bundled in the plugin JAR

These are shaded into `SDonations-<version>.jar` so the plugin runs on a stock Paper server without extra
downloads.

| Component | Version | License | Notes |
|---|---|---|---|
| [Xerial SQLite JDBC](https://github.com/xerial/sqlite-jdbc) | 3.54.1.0 | Apache License 2.0 | Includes the SQLite native libraries. SQLite itself is in the public domain. |
| [Google Gson](https://github.com/google/gson) | 2.14.0 | Apache License 2.0 | Relocated to `com.salkile.sdonations.libs.gson` to avoid clashing with the copy Paper provides. |

Relocating Gson means no classes are duplicated on the classpath; the license and attribution still apply.

## Provided by the server at runtime

These are `provided` scope: they are not bundled and are supplied by Paper. They are listed for
completeness because SDonations compiles against them.

| Component | Version | License |
|---|---|---|
| [Paper API](https://papermc.io) | 26.3.build.273-stable | MIT (Paper), GPLv3 (inherited from Bukkit/Spigot where applicable) |
| [Adventure](https://github.com/KyoriPowered/adventure) (api, key, text-minimessage, serializers) | 5.2.0 | MIT |
| [Guava](https://github.com/google/guava) and `failureaccess` | 33.6.0-jre / 1.0.3 | Apache License 2.0 |
| [Gson](https://github.com/google/gson) (server copy) | 2.14.0 | Apache License 2.0 |
| [Brigadier](https://github.com/Mojang/brigadier) | 1.3.11 | MIT |
| [fastutil](https://github.com/vigna/fastutil) | 8.5.18 | Apache License 2.0 |
| [commons-codec](https://commons.apache.org/proper/commons-codec/) | 1.16.0 | Apache License 2.0 |
| [error-prone annotations](https://github.com/google/error-prone) | 2.48.0 | Apache License 2.0 |
| [j2objc annotations](https://github.com/google/j2objc) | 3.1 | Apache License 2.0 |
| [javax.inject](https://github.com/javax-inject/javax-inject) | 1 | Apache License 2.0 |
| [auto-service annotations](https://github.com/google/auto) | 1.1.1 | Apache License 2.0 |
| [listenablefuture](https://github.com/google/guava) | 9999.0-empty-to-avoid-conflict-with-guava | Apache License 2.0 |

## Build and test only

Not distributed with the plugin.

| Component | Version | License |
|---|---|---|
| [JUnit Jupiter](https://junit.org) | 5.14.5 | Eclipse Public License 2.0 |
| [Maven Shade Plugin](https://maven.apache.org/plugins/maven-shade-plugin/) and [ASM](https://asm.ow2.io/) | 3.6.2 / 9.11.1 | Apache License 2.0 / BSD 3-Clause |

## Trademarks

Minecraft is a trademark of Mojang Studios. SDonations is an independent project and is not affiliated
with, endorsed by or sponsored by Mojang Studios, Microsoft, Tebex, CentralCart or CraftingStore. Provider
names are used only to describe interoperability.
