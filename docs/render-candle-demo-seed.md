# An Nhiên Candle — one-shot Render demo preparation

Status: **HP-authorized one-shot seed committed on Render**, 30 October 2026, 04:15:07 GMT+7. No deployment/configuration change, commit or push was performed. Public route readback completed after the Free instance woke up; live browser login across all five roles is still NOT RUN.
Base: deployed branch `deploy/render-demo`, SHA `db782c4cb3104af7fb10fecadc88552bb54f5566`.
Working branch: `codex/render-candle-demo-seed` in a separate worktree. Existing QA branches/evidence are untouched.

## Verified contracts and choice

Read `docs/SEED_MANIFEST.md`, identity/shop/catalog migrations and real services. Users have normalized unique identities, BCrypt hashes, ACTIVE/PENDING/LOCKED/DISABLED, email_verified_at and token_version. Roles are USER/VENDOR/MANAGER/ADMIN/SHIPPER. Guest/Ops is not an extra DB role. Shop owner is unique; approval grants VENDOR and rotates tokenVersion. Catalog requires ACTIVE product, APPROVED shop and active category.

The deployed app uses prod. Existing catalog/shipping seeders require `demo & !prod`; do not remove that guard or add demo to production. The QA refund seed is disposable-only and is NOT reused against Render.

**Selected: test-classpath-only one-shot tool.** Startup runner alternative would place privileged bootstrap code in every deployed application and require toggling environment/redeploy to enable and disable it. Render Free has no shell/one-off-job access, so running a separate operator process locally against the explicitly confirmed external PostgreSQL endpoint is the narrower option. This requires authorized external DB access; do not silently broaden network ACLs. No Render environment change or deployment is needed. If external DB access is unavailable, stop and ask HP; do not add a public bootstrap endpoint.

The tool temporarily starts the existing app on **127.0.0.1, port 0**, reusing its PasswordEncoder, RegistrationService, AuthenticationManager, CategoryService, ShopRegistrationService, ShopApprovalService and ProductService. Existing method security remains active. Internal service actors authenticate with actual persisted credentials, rather than fabricated role tokens. The one-shot process has ephemeral in-memory JWT/OTP configuration solely to instantiate the existing application; it neither uses nor changes the deployed JWT/OTP secrets. No email/OTP is issued. Notification reconciliation is off **only in this separate operator process**, to prevent unrelated Order/Notification work; deployed behavior is unchanged.

Flyway is validate-only in this entry point; pending/mismatched migrations fail. Hibernate remains validate. No schema migration, migration repair, reset, clean, financial fixtures or uploaded image files are created. The tool is absent from the production JAR; it requires separately built test classes and an explicit launcher.

## Exact proposed dataset

| Login username | Roles on initial creation |
|---|---|
| annhien_buyer | USER |
| annhien_vendor | USER, VENDOR through shop approval |
| annhien_admin | USER, ADMIN; separately confirmed bootstrap |
| annhien_manager (optional staff flag) | USER, MANAGER |
| annhien_shipper (optional staff flag) | USER, SHIPPER |

Emails and distinct passwords come from process environment. Use fictional `example.invalid` emails for this demo, not real customer data. Users are registered via RegistrationService and internally activated with UserEntity.activateEmail. This is an operator-only fixture action and does not weaken public email verification.

ADMIN bootstrap exception: only a **new, dedicated** annhien_admin identity may receive initial ADMIN; a separate enable/confirmation is mandatory. An existing matching username/email without this tool's audit provenance aborts and rolls back, rather than granting privileges. Manager/Shipper use existing RoleGovernanceService; VENDOR always comes from ShopApprovalService. Every created fixture receives an append-only audit provenance marker.

Shop: **An Nhiên Candle**, slug `an-nhien-candle-demo`, a clearly fictional pickup address. Category: **Nến thơm (demo)**, slug `nen-thom-demo`.

| Product | Price (VND) | Initial stock |
|---|---:|---:|
| Nến thơm Oải Hương 150g | 199000 | 30 |
| Nến thơm Vanilla 150g | 179000 | 25 |
| Nến thơm Sả Chanh 150g | 159000 | 40 |

All products are created through ProductService. No fake file keys/images are inserted. Buyer profile/address is not required for login/catalog; add a demo address through the existing UI if checkout is later approved. Shipping configuration and commission prerequisites are not silently seeded, so this is **not** proof that checkout is ready.

## Safety and rerun behavior

Preflight validates explicit opt-in, separate ADMIN confirmation, exact host/database, valid/distinct identities and strong distinct passwords (at least 16 characters, existing registration character/UTF-8 BCrypt limits). Remote JDBC URLs require verify-full TLS; unsafe TLS factories and credentials in URL are rejected. Credentials stay separate in DB_USERNAME/DB_PASSWORD. No environment dump, password/hash/OTP/JWT logging or public endpoint.

One outer transaction and a PostgreSQL advisory lock serialize the whole manifest. Existing rows require matching natural keys, ownership and this tool's audit provenance. Rerun inserts only missing rows; never resets hashes, stock, prices, moderation, account status, tokenVersion or existing privileges. A changed Admin/Vendor credential or revoked permission can stop rerun safely; obtain the current authorized inputs/review rather than restoring it automatically. Stock/price/status changes are preserved. No automatic cleanup/delete command exists.

## Local validation (disposable PostgreSQL only)

From this worktree, Java 21 + Docker Desktop:

```powershell
.\mvnw.cmd -Dtest=CandleDemoSeedTest,ArchitectureTest -Dit.test=CandleDemoSeedIT -Ppostgres-it verify
```

Tests provide randomly generated fixture passwords only to a fresh Testcontainers PostgreSQL 17.6 DB. Do not export Render DB variables while building/testing.

Actual final command, completed **30 October 2026, 03:51:51 GMT+7**, Java 21:

```powershell
.\mvnw.cmd -Ppostgres-it -Dit.test=CandleDemoSeedIT clean verify
```

Exit 0, BUILD SUCCESS: **715 unit/architecture tests + 8 PostgreSQL integration tests = 723 tests**, zero failures/errors/skips. Package/repackage succeeded as part of verify. This runs the full unit suite and only the explicitly selected seed integration suite; it does NOT claim a full project PostgreSQL regression. Test source = base SHA above plus the uncommitted files listed in this document; there is no new commit or remote CI run.

The eight IT cases prove fresh migration/validate and default no-seed, BCrypt plus real AuthenticationManager login and exact role sets, safe rerun after edited product name/price/stock/status and category slug, Buyer denial and Vendor foreign-product update denial, rollback on a non-seed identity collision, no role restoration after manual revocation, catalog visibility constraints, and the actual packaged one-shot entry point (disabled rejection, enabled creation, second enabled run without duplicates, no credentials in child output). Each case gets a new disposable PostgreSQL container; append-only refund/audit guards stay enabled and no TRUNCATE/reset is used.

Earlier local attempts caught a disposable-test cleanup conflict with the append-only refund guard, the Testcontainers loggerLevel URL parameter, and Spring Security 7's extra FACTOR_PASSWORD authority. The fixtures/expectations were corrected without modifying those production guards or role behavior. The final clean run above supersedes those failed attempts. Masked-input launcher parsing/check-only mode and absence of renderseed classes from the production JAR were also verified. Logs and file-hash receipt stay in ignored `.work/demo-seed/`; no live Render result is claimed.

## Render execution — HP confirmation required before use

1. HP reviews this exact tool/dataset and explicitly authorizes writing to the named Render demo database and creating the dedicated privileged accounts. No source commit/push/deploy or Render environment changes are implied by that authorization.
2. Build/review/test with Java 21 and Docker, **before setting external DB credentials**. Keep production network access credentials out of Maven tests/reports.
3. In a fresh private PowerShell session, set only process-scoped configuration (do not use `setx`, screenshots, shell transcripts or commit a .env). Obtain the external Render host and existing credentials privately. Do not paste a credential-bearing URL into chat/history.
4. Configure DB_URL as a credential-free JDBC URL to the confirmed external host/database, using `sslmode=verify-full&sslfactory=org.postgresql.ssl.DefaultJavaSSLFactory&connectTimeout=10&socketTimeout=30`. Set DB_USERNAME separately. Do not use the private Render hostname from outside Render or disable certificate validation.
5. Configure the following **names**; actual passwords are entered through the launcher's masked prompts or injected from a private environment. No real values belong in this document:

| Variable | Purpose |
|---|---|
| DEMO_SEED_ENABLED | exactly `true` |
| DEMO_SEED_CONFIRMATION | exactly `RENDER_CANDLE_DEMO_V1` |
| DEMO_ADMIN_ENABLED | exactly `true`, explicit new Admin bootstrap consent |
| DEMO_ADMIN_CONFIRMATION | exactly `CREATE_NEW_DEMO_ADMIN_V1` |
| DEMO_SEED_TARGET_HOST / DEMO_SEED_TARGET_DATABASE | exact intended external target |
| DB_URL / DB_USERNAME / DB_PASSWORD | target connection; password via masked prompt |
| DEMO_BUYER_EMAIL / DEMO_BUYER_PASSWORD | dedicated Buyer credentials |
| DEMO_VENDOR_EMAIL / DEMO_VENDOR_PASSWORD | dedicated Vendor credentials |
| DEMO_ADMIN_EMAIL / DEMO_ADMIN_PASSWORD | dedicated Admin credentials |
| DEMO_STAFF_ENABLED | optional `true` to also create Manager/Shipper |
| DEMO_MANAGER_EMAIL / DEMO_MANAGER_PASSWORD | required with staff flag |
| DEMO_SHIPPER_EMAIL / DEMO_SHIPPER_PASSWORD | required with staff flag |

6. `powershell -File scripts/demo/Invoke-CandleDemoSeed.ps1` is check-only and never connects. Only after approval, run `powershell -File scripts/demo/Invoke-CandleDemoSeed.ps1 -Run`. Use distinct passwords stored by HP in a password manager. The tool prints only status, fixture counts and generated IDs. Failure rolls back the batch; do not paste raw credentials or full DB logs into review.
7. Verify `/shops/an-nhien-candle-demo` and `/categories/nen-thom-demo`, then log in independently with each intended account on the deployed site. Public page verification is recorded below; live browser login/role-denial/ownership smoke across all five accounts is still NOT RUN. The one-shot seed itself authenticated Admin and Vendor through the real AuthenticationManager against the target DB before invoking the protected creation services.
8. Close the operator session after completion. The wrapper clears secrets it prompted for; delete any externally supplied DEMO_* and DB_* process variables or close that session. Do not add seed flags to Render at all for this one-shot design. If someone has added them manually, remove them through a separately authorized Render configuration change. Normal deployed startup cannot run this tool.

## Remaining deployment limitations

This does not fix SMTP/aggregate health DOWN. New public registrations still need working mail; only explicitly approved demo fixtures are activated internally. Render Free uploads remain ephemeral; no persistent image evidence is claimed. No order/payment/refund/finance/commission/notification transaction code, role policy, CSRF or migration is modified. Any future new production-write scope still requires authorization.

## Authorized Render execution and readback

HP explicitly confirmed the proposed dataset in chat, then entered the existing external DB connection and the five distinct account passwords into a local masked-input form and initiated the run. Secrets were passed to the one-shot process environment, never to command-line arguments or Git. An initial helper-only PowerShell 5.1 string-splitting incompatibility prevented launch; it was corrected and compatibility-checked before the successful run. Input validation also rejected invalid password combinations before any database connection. No seed process/transaction was started by those validation failures.

Sanitized operator receipt: **exit 0, SEED_COMMITTED**, 2026-10-29T21:15:07Z / **30 October 2026, 04:15:07 GMT+7**, target `dpg-dbhpqq0n74is73eni0o0-a` / database `uteexpress`. All five dedicated usernames were created/resolved; shop ID **1**, category ID **1**, product IDs **1, 2, 3**. The private input helper cleared inputs/process environment and was closed after the seed process exited. No Render environment, network ACL, compute plan or deployment was changed.

| Username | Initial roles |
|---|---|
| annhien_buyer | USER |
| annhien_vendor | USER, VENDOR |
| annhien_admin | USER, ADMIN |
| annhien_manager | USER, MANAGER |
| annhien_shipper | USER, SHIPPER |

Read-only HTTP checks, completed by **04:20:30 GMT+7**:

| Route | Result |
|---|---|
| `/` | 200, An Nhiên Candle present |
| `/products` | 200, candle products present |
| `/shops/an-nhien-candle-demo` | 200, correct shop; all three product cards also confirmed in live browser |
| `/categories/nen-thom-demo` | 200, correct category |
| `/products/1` | 200, Nến thơm Oải Hương 150g |
| `/products/2` | 200, Nến thơm Vanilla 150g |
| `/products/3` | 200, Nến thơm Sả Chanh 150g |
| `/login` | 200, login page only; not a five-role login smoke PASS |
| `/actuator/health` | **503 / DOWN**, existing SMTP issue remains open |

The first `/` and `/products` requests timed out during Render Free cold start. Both passed a separate warm recheck; original timeouts remain in evidence, rather than being overwritten. Browser showed the actual shop and the three correct price cards after wake-up.

**Open UI finding (not changed by this seed):** the shop page visibly renders “Chưa có sản phẩm” above the three valid product cards. The existing `templates/shops/detail.html` places `th:if` and `th:replace` on the same empty-state element. This is a separate template/display issue, not absent seeded products; review/fix in a separate UI change. Product images are intentionally absent and use the existing placeholder; no fabricated file references were inserted.

Local, ignored evidence: `.work/demo-seed/render-write-result.json`, `operator-consent.json`, `render-public-readback.json`, `render-public-warm-recheck.json`, and the original `verification.json`. The original test receipt/hashes remain unchanged. This runtime section is a documentation-only addendum after testing; production Java/templates/configuration/migrations and the tested seed Java sources remain unchanged. No claim of complete production/demo/security acceptance is made.
