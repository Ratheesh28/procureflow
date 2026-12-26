# Deploying ProcureFlow on Railway

Status on 2026-12-26: **deployed** at <https://procureflow-app-production.up.railway.app>. See
[What has and has not been verified](#what-has-and-has-not-been-verified) before you start.

Railway facts below were read from Railway's documentation on 2026-12-16. Prices, limits and menu names change;
check the linked page when something looks different.

## Architecture

```
Browser --HTTPS--> Railway edge --HTTP--> [ Service 1: ProcureFlow, one container ]
                                             React build + Spring Boot API (Java 21)
                                                      |  private network
                                          [ Service 2: MySQL + persistent volume ]
```

- One public address serves the pages and `/api`, so session cookies and CSRF protection work without any CORS rule.
- The database has **no public address**.
- One instance only. Sessions and the sign-in limit live in memory.

## Files that make this work

| File | Purpose |
|---|---|
| `Dockerfile`, `.dockerignore` | Three stages: build React, package the JAR, run on a Java 21 JRE as a non-root user |
| `backend/src/main/resources/application-prod.properties` | Production settings |
| `backend/db/schema.sql` | Tables (the only schema definition) |
| `backend/db/production/runtime-user.sql` | Restricted database account for the application |
| `backend/db/production/first-data.example.sql` | Template for first departments, budgets and users |
| `scripts/new-password-hash.ps1` | Turns a typed password into a BCrypt hash |
| `scripts/build-production.ps1` | Builds `backend/target/procureflow.jar` locally |
| `.env.example` | The variable names, with placeholders |

There is **no `railway.json` or `railway.toml`**: Railway has deprecated that format and new services cannot use it
([reference](https://docs.railway.com/config-as-code)). The replacement needs TypeScript and the Railway CLI, which
this project does not need. Railway finds the root `Dockerfile` by itself; the few other settings are made in the
dashboard (step 6).

## Before you start

1. Verify locally (both commands ask for the **test** database details and the demo password, hidden):

```powershell
.\scripts\run-fullstack-verification.ps1
```

```powershell
.\scripts\run-fullstack-verification.ps1 -Production
```

2. Push the project to GitHub. Check `git status` first: no `.env`, `*.local.sql`, reports or `target/` folder
   should be listed.
3. You need a Railway account. Initialising the database (step 4) also needs the
   [Railway CLI](https://docs.railway.com/cli) and MySQL Workbench or the `mysql` client.

## 1. Create the project and connect GitHub

1. In Railway: **New Project** > **Deploy from GitHub repo**, authorise Railway for this repository only, and pick it.
2. Keep the root directory as the repository root (the `Dockerfile` is there). The build log should say
   `Using detected Dockerfile!`.
3. The first deployment will **fail**, on purpose: the database settings are missing, and the log says
   `Production configuration is not safe: DB_URL is not set; ...`.

## 2. Add MySQL

1. On the project canvas: **Create** > **Database** > **MySQL**. Keep the service name `MySQL` (the variable
   references below use it).
2. Do **not** enable public access (TCP proxy) for it.

## 3. Check persistent storage

Open the MySQL service and confirm a **volume** is attached (mounted at `/var/lib/mysql`). Without a volume the data
is lost on redeploy. Plan limits for volume size: Free and Trial 0.5 GB, Hobby 5 GB
([plans](https://docs.railway.com/pricing/plans)).

## 4. Initialise the database (once)

**How the live database was set up (2026-12-26):** the SSH tunnel described below did not work (Railway refused to
forward a port for `--tunnel-only`, and SSH does not wake a sleeping service). Instead, the files in
[deploy/db-bootstrap](../deploy/db-bootstrap) were run once inside Railway, which reaches MySQL over the private network:

1. Copy `backend/db/schema.sql` next to the Dockerfile and `bootstrap.sh` in an empty folder.
2. On the application service set `DB_PASSWORD` to a generated value (letters and digits), and add temporary
   references `BOOTSTRAP_DB_HOST`, `BOOTSTRAP_DB_PORT`, `BOOTSTRAP_DB_NAME` and `BOOTSTRAP_ROOT_PASSWORD`
   (`${{MySQL.MYSQLHOST}}`, `MYSQLPORT`, `MYSQLDATABASE`, `MYSQLPASSWORD`), with `--skip-deploys`.
3. For the demo accounts run `scripts/railway-create-accounts.ps1`. It asks for the addresses and passwords and
   stores only the addresses and BCrypt hashes, in two more temporary variables.
4. `railway up <folder> --path-as-root --service procureflow-app`, then read the deployment log for
   `PF_BOOTSTRAP_OK`. The deployment is marked failed because it has no web server; the running application stays.
5. Delete the temporary variables (root password first) and remove that deployment.

The job applies the schema only to an empty database, stops on a partial one and deletes nothing. The live accounts
were created by an earlier version with fixed addresses; the version that reads them from a variable has been tested
against a local MySQL 8.0 only. The manual method below has not been used.

Connect through an SSH tunnel, which is encrypted and needs no public database address
([railway connect](https://docs.railway.com/cli/connect)). The first time, the CLI asks to register an SSH key.

```powershell
railway login
```

```powershell
railway link
```

```powershell
railway connect MySQL --tunnel-only --port 3307
```

Leave that window open. In MySQL Workbench, make a connection to host `127.0.0.1`, port `3307`, user `root`, with the
password from the MySQL service's `MYSQLPASSWORD` variable (type it into Workbench only). Then:

1. Run `SELECT VERSION();`. The project was developed on MySQL 8.0; it needs 8.0.16 or later. A newer major
   version has not been tested.
2. Run `SHOW DATABASES;` and select the database named in `MYSQLDATABASE` (usually `railway`): `USE railway;`.
3. Run `backend/db/schema.sql`. It only creates tables; a second run fails and changes nothing.
4. Run `backend/db/production/runtime-user.sql`. It shows the new account's generated password **once**: copy it
   straight into the `DB_PASSWORD` variable in step 5.
5. Create the first users (next section).

Do not import data from your local or test database.

## 5. Set the application variables

In the **ProcureFlow** service > **Variables**:

| Variable | Value |
|---|---|
| `DB_URL` | `jdbc:mysql://${{MySQL.MYSQLHOST}}:${{MySQL.MYSQLPORT}}/${{MySQL.MYSQLDATABASE}}?sslMode=REQUIRED` |
| `DB_USERNAME` | `procureflow_app` |
| `DB_PASSWORD` | the password generated in step 4 (mark it sealed if offered) |
| `RAILWAY_DEPLOYMENT_DRAINING_SECONDS` | `25` (time to finish running requests when a version is replaced) |

Do not set `PORT`: Railway provides it. `SPRING_PROFILES_ACTIVE=prod` is already set in the image.

Why this `DB_URL`: Spring needs a `jdbc:mysql://` address (Railway's `MYSQL_URL` starts with `mysql://` and contains
the root password, so do not use it). `MYSQLHOST` is the private network name. Traffic on Railway's
[private network](https://docs.railway.com/networking/private-networking) is encrypted with WireGuard;
`sslMode=REQUIRED` adds TLS between the application and MySQL (it encrypts but does not verify the server's
certificate, which relies on the private network).

Start-up refuses: a missing setting, a non-JDBC URL, credentials inside the URL, TLS switched off, the `root` user,
demo seeding, or a non-Secure session cookie.

Optional variables (defaults are fine for a portfolio):

| Variable | Default | Meaning |
|---|---|---|
| `JAVA_TOOL_OPTIONS` | `-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError` | Java memory |
| `DB_POOL_MAX` / `DB_POOL_MIN_IDLE` | `8` / `2` | Database connections |
| `DB_POOL_IDLE_TIMEOUT_MS` | `600000` | When spare connections close |
| `TOMCAT_MAX_THREADS` | `50` | Request threads |
| `PROCUREFLOW_LOGIN_MAX_ATTEMPTS_PER_ACCOUNT` | `5` | Failed sign-ins per address and email |
| `PROCUREFLOW_LOGIN_MAX_ATTEMPTS_PER_CLIENT` | `30` | Failed sign-ins per address |
| `PROCUREFLOW_LOGIN_WINDOW` | `15m` | How long they are counted |

## 6. Service settings

In the ProcureFlow service > **Settings**:

- **Healthcheck Path:** `/actuator/health/readiness` (timeout: keep the default 300 seconds).
- **Restart policy:** On Failure (the default).
- **Replicas:** 1. More would break sessions and the sign-in limit.

The health check runs only **while a deployment starts**; Railway does not keep monitoring it afterwards
([healthchecks](https://docs.railway.com/deployments/healthchecks)). It answers `{"status":"UP"}` (200) only when the
application and the database work, otherwise `{"status":"DOWN"}` (503).

## 7. Public HTTPS address and first check

**Settings** > **Networking** > **Generate Domain**. Then check:

- The login page loads, and signing in works.
- `https://<your-domain>/actuator/health/readiness` shows `UP`.
- Refreshing `/dashboard` or `/budgets` still shows the page.
- In the browser's developer tools, the `JSESSIONID` cookie is `Secure`, `HttpOnly`, `SameSite=Lax`.
- **The sign-in limit sees your real address.** Temporarily add the variable
  `LOGGING_LEVEL_COM_PROCUREFLOW_SECURITY` = `DEBUG`, sign in six times with a made-up email, and find
  `Sign-in temporarily refused for client ...` in the logs. It should show your own public IP (or its IPv6 /64), not
  an address starting `10.` or `100.`. Remove the variable afterwards. If it shows a platform address, all visitors
  share one limit; see [Limitations](#limitations).

## 8. Logs, updates, stopping

- **Logs:** open a deployment > **Build Logs** or **Deploy Logs**. Passwords, session IDs and CSRF tokens are not
  logged by the application.
- **Updates:** push to the connected branch; Railway builds and deploys it. A service with a volume (MySQL) has a
  short downtime when redeployed. Schema changes are new SQL scripts run by you, never automatic.
- **Stop:** remove the active deployment of the application service (and of MySQL if you want it stopped too).
  Take a backup first. Do **not** delete the MySQL service or its volume unless you mean to lose the data.
- **Spending limit:** Workspace **Usage** page > **Set Usage Limits**: an email alert and/or a hard limit (minimum
  $10) that takes everything offline when reached ([cost control](https://docs.railway.com/pricing/cost-control)).

## 9. Backup and recovery

- **Volume backups:** MySQL service > **Backups**. Turn on daily and weekly schedules (they are not on by default on
  the Hobby plan), or take a manual backup. To restore: pick the backup > **Restore** > review the staged change >
  **Deploy**. The previous volume is kept ([backups](https://docs.railway.com/volumes/backups)). Wiping a volume also
  deletes its backups.
- **A copy on your computer:** with the tunnel from step 4 open (`backups\` is ignored by Git):

```powershell
New-Item -ItemType Directory -Force backups | Out-Null
```

```powershell
& "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysqldump.exe" -h 127.0.0.1 -P 3307 -u root -p --single-transaction --set-gtid-purged=OFF --result-file=backups\procureflow.sql railway
```

The dump contains password hashes: keep it private.

## Creating users

There is no registration page and no administration screen; users are added by the database administrator.

1. Build the JAR once on your computer, then make one hash per user (the password is typed hidden):

```powershell
.\scripts\build-production.ps1
```

```powershell
.\scripts\new-password-hash.ps1
```

2. Copy `backend/db/production/first-data.example.sql` to `first-data.local.sql` (ignored by Git), fill it in, run it,
   check the two result tables, then type `COMMIT;`.

To disable someone: `UPDATE users SET active = FALSE WHERE email = '...';` (takes effect on their next action).
To change a password: make a new hash and `UPDATE users SET password_hash = '...' WHERE email = '...';`.

## Showing it to recruiters safely

- Use invented names, departments and amounts only.
- Show the screenshots in `docs/screenshots/` or a screen recording publicly.
- For a live demo, sign in yourself, or create an account for that person with its own password and disable it
  afterwards.
- Never publish a Manager or Finance password. The demo accounts of local development are never created in production.

## Resources and cost

Measured on 2026-12-16 on Windows, **not** in a Linux container and **without database traffic**: the production JAR
with `-Xmx256m` used 343 MB idle (peak 389 MB). Local start-up took 8 to 16 seconds. MySQL's memory was not
measured.

| | Free | Trial | Hobby |
|---|---|---|---|
| RAM per service | 0.5 GB | 1 GB | up to 48 GB |
| Volume | 0.5 GB | 0.5 GB | 5 GB |
| Price | $0, very small monthly credit | one-time $5 credit (30 days) | $5/month, includes $5 of usage |

Usage is billed at about $10 per GB of RAM per month, $20 per vCPU per month, $0.15 per GB of volume per month and
$0.05 per GB of network egress ([plans](https://docs.railway.com/pricing/plans)).

- **512 MB for the application:** likely enough for a few users, with little headroom. Not proven. 1 GB is the safer
  choice.
- **Estimate, not a measurement:** application and MySQL together around 0.8 to 1 GB of RAM, so roughly $8 to $10
  per month if both run all the time. That is more than Hobby's included $5. **Do not expect free permanent
  hosting.** When credit runs out, services stop.
- **Sleeping (Serverless setting):** a service sleeps after 5 to 10 minutes without outgoing traffic, and open
  database connections count as traffic. To let the application sleep set `DB_POOL_MIN_IDLE=0` and
  `DB_POOL_IDLE_TIMEOUT_MS=60000`. The next visit is slow (it may show an error once), and everyone has to sign in
  again. Do not add artificial keep-alive requests ([serverless](https://docs.railway.com/deployments/serverless)).

## Security summary

- Session cookie `HttpOnly`, `Secure`, `SameSite=Lax`, host-only, 30-minute timeout; new session ID at sign-in.
- CSRF token required on every change, including sign-in and sign-out.
- Sign-in limit: 429 with `Retry-After`; no permanent lockout; same answer for unknown accounts.
- Content Security Policy without `unsafe-inline` or `unsafe-eval`; no framing; `nosniff`; `no-referrer`; HSTS over
  HTTPS; API responses are never cached. Hashed asset files are cached for a year.
- Only `/actuator/health/readiness` is public, and it shows only UP or DOWN.

## Limitations

- The sign-in limit is in memory: a restart clears it, it does not work across several instances, and an attacker
  using many addresses is only slowed per address.
- People behind one network address share the per-address limit, so one person's failures can delay the others for
  up to 15 minutes.
- If Railway ever stops sending `X-Real-IP`, everyone appears as the proxy and shares one limit; 30 failed attempts
  would then block all sign-ins until the window ends. Check step 7.
- `X-Real-IP` is trusted only from private network addresses. Any other service inside the same Railway environment
  could send its own value, so do not add untrusted services to the project.
- Visitors can create anonymous sessions by calling `/api/auth/csrf`; a deliberate flood could use up memory. There
  is no web application firewall.
- Restarting or redeploying signs everyone out.

## What has and has not been verified

Verified on the development machine (Windows):

- 2026-12-17, **packaged JAR with the `prod` profile over HTTPS, real MySQL (`_test` database), real browser:**
  32 Playwright tests passed, 0 failed (`run-fullstack-verification.ps1 -Production`).
- 2026-12-17: the 223 backend tests that need no database passed; frontend lint clean, 91 unit tests passed,
  production build succeeded.
- 2026-12-16: the production JAR refuses unsafe settings; readiness is `DOWN` with an unreachable database; the
  sign-in limit message appears after five failures; no Content Security Policy violations in the browser.
- 2026-12-16: `npm audit` found 0 vulnerabilities; OSV listed none for the 94 backend runtime libraries.

Verified on Railway, 2026-12-26:

- The Docker image built from `main` and started with the `prod` profile (27 to 47 seconds).
- MySQL 9.7.4: seven tables with the expected keys, constraints and indexes; Hibernate `validate` passed.
- `procureflow_app` has only SELECT, INSERT, UPDATE and DELETE and connects over TLS.
- Public site: HTTPS and HSTS, redirect from http, security headers, `Secure`/`HttpOnly`/`SameSite=Lax` cookie, 403
  without a CSRF token, 401 for anonymous API calls, page refresh on application routes, assets and fonts, readiness.
- Both services sleep when idle. The first request after sleeping took 46 seconds and answered 502 once.
- Memory just after start: application about 430 MB of 512 MB, MySQL about 315 MB.
- The author reports having verified the live application manually (the individual steps were not recorded).

**Not yet verified:**

- The SQL scripts under `backend/db/production/`.
- Memory under load, and how long the Free plan credit lasts.
