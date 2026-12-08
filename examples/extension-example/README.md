# Example extension

A complete, minimal SDonations extension that registers a fourth store connector using only the public
API.

```bash
# 1. install the API artifact into your local repository
cd ../..
mvn install -DskipTests

# 2. build the extension
cd examples/extension-example
mvn package
```

Then drop `target/sdonations-extension-example-1.0.0.jar` into `plugins/` next to SDonations and set
`webhook-secret` in `plugins/SDonationsExampleExtension/config.yml`.

Point your test client at `POST http://localhost:8089/examplestore/webhook` with an
`X-Example-Signature` header containing `HMAC-SHA256(secret, rawBody)` in hex, and a body such as:

```
id=123&player=Notch&product=vip_gold&amount=49.90&currency=BRL
```

The purchase appears in `/sd history`, reward rules in `rewards.yml` match it, the announcement and the
Discord embed fire — exactly like the built-in providers.
