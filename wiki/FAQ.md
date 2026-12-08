# FAQ

**Does SDonations process payments?**
No. Your store (CentralCart, Tebex, CraftingStore) takes the money. SDonations receives the resulting webhook
and does the server-side work: store the transaction, deliver rewards, announce, notify Discord.

**Does it require a resource pack?**
No. The player face is drawn with coloured block characters that exist in the vanilla font. No pack, no client
mod, works on vanilla clients.

**Does it support Bedrock players?**
Partly, and honestly: only players who have joined through **Floodgate** at least once have a converted skin,
and custom geometry is lost. Everything else — rewards, announcements — works normally for Bedrock players.
Set `skin.bedrock-lookup: false` to skip the extra lookup.

**Does it support offline players?**
Yes. Rewards are queued and delivered when the player joins (`players.allow-offline: true`, per-command
`offline: QUEUE`). Commands that accept offline names can run immediately with `offline: RUN`.

**Can I use multiple stores at once?**
Yes. All three connectors can be enabled simultaneously, each on its own path. Deduplication is per provider,
so the same order in two stores is two purchases — which is correct.

**Can I create custom connectors?**
Yes. Implement `StoreConnector` and register it through `ExtensionRegistry`; it immediately gets validation,
persistence, deduplication, reward rules, announcements and Discord delivery. See [Public API](Public-API).

**Does it support MySQL?**
No. SQLite only in 1.0. `type: mysql` logs a warning and falls back to SQLite. This is a real limitation, not
a documentation gap.

**What happens if Discord is unavailable?**
Nothing bad for the purchase. Discord delivery is a queued, retried side effect. Rewards and chat
announcements are unaffected, and the failure is counted in `/sd status`.

**How are refunds handled?**
The refund webhook flips the transaction to `REFUNDED` and runs the revocation commands configured for that
rule. Cancellation requests do **not** revoke by default, because the paid period is still running.
CraftingStore sends no refund webhooks at all — see [CraftingStore Setup](CraftingStore-Setup#known-limitations).

**How do I avoid double rewards?**
You do not have to do anything: three layers (signature, `provider + transaction id` unique index, provider
event id) plus persisted per-operation state. A replayed webhook is acknowledged and ignored.

**Can a webhook run an arbitrary command?**
No. Commands come only from `rewards.yml`. Payload values are substituted into placeholders, never executed.

**Do I need to restart after changing config?**
No for most files — `/sd reload`. Yes for `webhooks.port`, `webhooks.bind-address` and `storage.*`.

**Does it work on Paper forks?**
It targets the official Paper 26.3 API. Forks that keep the API compatible should work; that is not verified
here, and it is not claimed.

**Is it free?**
Yes, MIT licensed. Commercial use, modification and redistribution are permitted subject to the license
terms. There is no paid tier and no licence key.

**Why is the plugin jar 12 MB?**
It bundles the SQLite JDBC driver, including native libraries for several platforms, so it works on a stock
server without extra downloads. Gson is bundled and relocated to avoid clashing with Paper's copy.

---

<sub>Developed by tybakk (salkile).</sub>
