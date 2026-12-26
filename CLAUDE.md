# ProcureFlow

Purchase Request Approval & Budget Management System. Individual portfolio project; the author is learning Spring Boot, so work incrementally and keep code simple and explainable in an interview.

## Stack
Java 21, Spring Boot 4.1 (Web MVC, Data JPA/Hibernate, Security, Validation), MySQL 8, Maven, JUnit, Mockito. Frontend (`frontend/`): React 19, Vite, JavaScript, custom CSS, React Router, Lucide, Recharts, native fetch, Vitest + Testing Library.

Do not introduce: JWT, Lombok, TypeScript, Redux, Kafka, Redis, microservices, or other unnecessary dependencies. Docker is used only to package the deployment (root `Dockerfile`, requested by the author).

## Business rules
- Roles: `EMPLOYEE`, `MANAGER`, `FINANCE`. All roles may create their own purchase requests.
- States: `DRAFT`, `PENDING_MANAGER`, `PENDING_FINANCE`, `APPROVED`, `REJECTED`.
- Only the owner can edit a request, and only while it is `DRAFT`.
- Total <= INR 10,000: Manager approval. Total > INR 10,000: Manager, then Finance.
- Managers approve only within their own department. Finance has organisation-wide financial authority.
- No self-approval and no unauthorised approval.
- Rejection requires a non-empty reason.
- The backend calculates all totals with `BigDecimal`; never trust client totals.
- Available budget = allocated - committed. Pending requests do not reserve funds.
- Check available budget at submission (on failure stay `DRAFT`) and at final approval (on failure keep the current pending state).
- Final approval commits budget exactly once.
- Finance may adjust allocations, but never below the committed amount.
- Keep approval history and budget adjustment history.
- Out of scope: payments and purchase orders.

## Architecture
Layered monolith in `backend/`, base package `com.procureflow`:
`controller` -> `service` -> `repository` -> `entity`, plus `dto`, `security`, `exception`, `config`.
- Controllers stay thin; business rules and `@Transactional` live in services.
- API exposes DTOs, not entities.
- Approval and budget updates are transactional and use pessimistic database locks to prevent overspending and repeated approvals.

## Database
Tables: `departments`, `users`, `department_budgets`, `purchase_requests`, `purchase_request_items`, `approval_history`, `budget_adjustments`.
- A department has many users and requests, and at most one budget (unique `department_id`; creating it is the service layer's job).
- A request has a requester, a department (copied at creation), many items and many history rows. A budget has many adjustments.
- Only `PurchaseRequest.items` is bidirectional and cascades (with orphan removal). No other cascades; foreign keys restrict deletes.
- History entities are `@Immutable`. Money is `BigDecimal` / `DECIMAL(19,2)`. Timestamps are `Instant`, stored as UTC.
- Enums are stored as `VARCHAR` (`@Enumerated(STRING)` + `@JdbcTypeCode(SqlTypes.VARCHAR)`).

Schema management: handwritten SQL in `backend/db/schema.sql`, applied manually by an administrator; Hibernate uses `ddl-auto=validate`. Keep SQL and entities in step. Once the schema has been applied, make changes as new scripts, not by editing it destructively.

## Authentication
- Spring Security form login at `POST /api/auth/login` (form fields `email`, `password`); `/api/auth/logout`, `/api/auth/csrf`, `/api/auth/me`. Everything else requires login by default.
- `AppUserDetailsService` -> `AuthenticatedUser` (session principal; password hash erased after login). Authorities are `ROLE_EMPLOYEE`, `ROLE_MANAGER`, `ROLE_FINANCE`; no hierarchy. Use `@PreAuthorize` on services.
- Emails are normalised with `User.normaliseEmail` (trim, lower-case). Passwords use BCrypt (cost 12), max 72 UTF-8 bytes.
- CSRF token is session-backed; clients fetch a new one after login and logout. Errors are `ApiError` JSON (401 / 403).
- Demo data: `DevDataSeeder`, only with `procureflow.seed.enabled=true` and never under profile `prod`. Local development only.

**Required for all later business services:** read the acting user's current active status, role and department from the database. The session holds a snapshot from login that may be stale, so never rely on session authorities alone for approvals, budget management or access to sensitive records.

**Before any public deployment:** follow `docs/DEPLOYMENT.md`; no shared demo accounts, never publish a privileged password.

## Production (deployment preparation)
- Target: one Railway project, two services (this app from the `Dockerfile`, MySQL on the private network). **Deployed 2026-12-26:** https://procureflow-app-production.up.railway.app (service `procureflow-app`, auto-deploys on push to `main`). Database work goes through `deploy/db-bootstrap/` over the private network, not SSH (see `docs/DEPLOYMENT.md` step 4). Creating or changing cloud resources needs the author. Docs: `README.md`, `docs/ARCHITECTURE.md`, `docs/API.md`, `docs/DEPLOYMENT.md`; keep them in step with the code. No `railway.json` (deprecated by Railway); settings are made in the dashboard. Guide: `docs/DEPLOYMENT.md`.
- Profile `prod` (`application-prod.properties`): `ProductionSettingsCheck` (registered in `main`) refuses missing/unsafe settings; Secure cookie; `server.port=${PORT:8080}`; Tomcat reads `X-Real-IP` / `X-Forwarded-Proto` from private addresses only. Default profile ignores forwarding headers. Seeding stays impossible in prod.
- Same origin: Maven profile `production` copies `frontend/dist` into the JAR with a copy-resources step (a `<resources>` entry in a profile drops `application.properties`). `WebConfig.PAGE_ROUTES` lists the React routes: add a route there when adding a page. `/api/**`, unknown paths and missing assets are never answered with index.html.
- Security: CSP without `unsafe-inline` (no inline `<script>`/`<style>` or `style="..."` markup; React style props are fine), no-referrer, Permissions-Policy, HSTS on HTTPS. Public: built files, page routes, `GET /api/auth/csrf`, `GET /actuator/health/readiness`.
- Sign-in limit: `LoginRateLimiter` + `LoginRateLimitFilter` (in-memory, bounded; per client+email 5 and per client 30 per 15 min; successes not counted; 429 + Retry-After). No per-email-only counter (no lockout of others).
- Accounts: `backend/db/production/*.sql`; hashes from `scripts/new-password-hash.ps1` (`PasswordHashTool`, run from the JAR).
- `run-fullstack-verification.ps1 -Production`: builds the JAR, runs it with `prod` over local HTTPS on the `_test` database, runs the e2e tests plus `e2e/production.spec.js`. Demo users must already exist there.
- Verified 2026-12-17: `-Production` browser run 32/32 (packaged JAR, `prod`, HTTPS, `_test` database); 223 backend tests that need no database pass; 91 Vitest, lint, build. No saved report for the latest full Maven or API verification runs, so record no counts for them until the author gives the summary lines. Verified on Railway 2026-12-26: Docker build, start-up, readiness, public HTTPS security and routing checks. The author reports manual verification of the live application (steps not itemised). **Not verified:** the `backend/db/production` SQL scripts.

## Purchase requests
- `/api/requests`: `POST`, `GET`, `GET /{id}`, `PUT /{id}`, `POST /{id}/submit`, `GET /{id}/history`. Details and examples in README.
- Business operations start with `CurrentUserService.require(...)`; a changed or inactive account gets 401 and its session is ended.
- Read access: owner always; others never see drafts; managers see their department's submitted requests; Finance sees all submitted. Hidden and missing both give 404; visible but not owned gives 403 on changes.
- A draft's department follows its owner on edit and submit, and is fixed once submitted.
- Edit and submit lock the request row (`findByIdForUpdate`) in a `READ_COMMITTED` transaction, so a waiting operation reads current items. **Lock order: request row, then budget row.**
- Submission checks the budget without locking or changing it. Final approval locks the budget row (see Approvals and budgets).
- Max 50 items per request.
- Errors: `GlobalExceptionHandler` returns `ApiError` (400/401/403/404/409). No catch-all handler, so Spring Security's handling is untouched.

## Approvals and budgets
- Endpoints: `GET /api/approvals/pending`; `POST /api/requests/{id}/approve|reject` (body requires `expectedStatus` = PENDING_MANAGER or PENDING_FINANCE; reject also requires a non-blank `reason`); `GET /api/budgets`, `GET /api/budgets/{departmentId}`; Finance only: `PUT /api/budgets/{departmentId}/allocation`, `GET /api/budgets/{departmentId}/history`. Details and JSON in README.
- Transitions: PENDING_MANAGER + total <= 10000.00 -> APPROVED (commit budget); > 10000.00 -> PENDING_FINANCE (no commit); PENDING_FINANCE -> APPROVED (commit); reject -> REJECTED (no budget change). Manager only at the manager stage, Finance only at the finance stage, never the requester, no Admin override, no budget creation endpoint.
- Services: `ApprovalService`, `BudgetService`; `@PreAuthorize` first, then `CurrentUserService.require`. Approve, reject and allocation change are `@Transactional(isolation = READ_COMMITTED, rollbackFor = Exception.class)`. All refusals happen before any change; request and budget are flushed before the history row is saved.
- **Lock order: request row, then budget row** (`findByIdForUpdate`, then `findByDepartmentIdForUpdate`). Allocation changes lock only the budget row, with the same query. Never load a budget before locking it (Hibernate would keep the stale copy). Reads of allocated/committed for decisions come from the locked row.
- Check precedence (error codes): role 403, account 401, input 400, hidden/missing 404 (identical text), own request 403, draft/terminal 409, wrong stage approver 403, stale `expectedStatus` 409, budget 409. Do not reorder: tests pin it.
- Allocation: never below committed, unchanged value refused (409), reason required, history Finance-only, other departments' budgets give 404.
- Demo data now 8 users (2 Employees, 4 Managers, 2 Finance): added `manager2.hr` and `finance2`.
- Tests: `ApprovalServiceTests`, `BudgetServiceTests`, `ApprovalApiTests`, `BudgetApiTests`, `ApprovalMethodSecurityTests` (no database); `ApprovalMySqlTests` (test DB: concurrent same-request approvals, competing requests, approval vs allocation cut, rollback when history/audit fails; each blocks workers behind a lock held by the test, bounded waits, final state read through JdbcTemplate). Worker threads need a SecurityContext because services use `@PreAuthorize`.

## Automated API verification
- `scripts/verify-api.ps1` (PowerShell 5.1, real HTTP, cookie jar and CSRF handled): authentication checks always; purchase request, approval and budget checks only with `-IncludeWrites` (`checks/PurchaseRequests.ps1`, `Approvals.ps1`, `Budgets.ps1`).
- Isolation: `-IncludeWrites` needs the proof `run-api-verification.ps1` sets (`PROCUREFLOW_ISOLATED_TEST_APP=<port>:<pid>`, set only after the `_test` database check and after proving the listener on the port is a child of the app it started); `verify-api.ps1` re-checks it, there is no override and port 8080 is never accepted. The launcher also sets `SPRING_DATASOURCE_*` to the test database. Port 8081 alone is not proof.
- Reruns: successful runs permanently add requests, history, committed budget (about 26,300 IT / 10,300 HR per run) and allocation changes to the test database; nothing is deleted. Checks use before/after committed amounts, top up allocations through the API first, and restore temporary allocations in `finally`. Login failures and unexpected errors are FAILs; skips are listed with reasons. Helpers in `scripts/lib/ApiTestKit.ps1`; one file per feature in `scripts/checks/` (add `Test-<Feature>` for each new milestone and call it from `verify-api.ps1`).
- Write checks run only through `scripts/run-api-verification.ps1`: a second app on port 8081 against the `_test` database (refuses a URL not ending `_test`), demo users seeded there only. Never run `-IncludeWrites` against the main database without the author's approval.
- The runner refuses port 8080 and non-`_test` databases, and waits for `finance2` (the last seeded account) to log in (the seeder never overwrites existing users' passwords). Script variable names ignore case: the kit's `$script:ApiBaseUrl` must never be renamed `BaseUrl` (it overwrote the `-BaseUrl` parameter once).
- **PowerShell 5.1 keeps headers passed with `-Headers` in the `WebRequestSession`.** A "no CSRF" request therefore silently re-sent the previous header (stale token: 403 by accident; valid token: 200). `Invoke-Api` clears `$Session.Web.Headers` before and after every request; do not remove that. This was a script defect, not a Spring Security one. Negative tests must also check the state afterwards (still DRAFT, no history) so one failure cannot cascade.
- Verified by the author: full Maven suite 220 tests, 0 failures, 0 errors, 0 skipped, BUILD SUCCESS (local MySQL, includes the 12 `ApprovalMySqlTests`). First API verification run: 171 passed, 3 failed (the header defect above), 2 skipped (missing-budget, covered by unit tests); all approval and budget checks passed. Without database credentials, after the fix and the new `CsrfPurchaseRequestMySqlTests`: 221 tests, 192 passed, 1 error (`contextLoads`), 28 skipped. Not yet verified: the corrected API verification run and the new CSRF test.
- `scripts/run-tests.ps1` runs the full Maven suite, prompting for missing `DB_*` / `TEST_DB_*`.
- Scripts prompt for passwords hidden; never put credentials, tokens or session IDs in scripts, output or reports. Checks must not approve requests or touch budgets until those features exist.

## Security restrictions
- Session-based authentication with CSRF protection. Never disable Spring Security or CSRF.
- No JWT, OAuth or external identity providers. No permissive CORS rules (Vite proxy in development, same origin in production).
- Prefer same-origin production deployment.
- Enforce authorisation on the server.
- Credentials only through `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`. Never hardcode or commit secrets.
- No destructive database operations. No automatic schema changes. The app's database user has only SELECT, INSERT, UPDATE, DELETE.
- Tests that write data use a separate `_test` database (`TEST_DB_URL`, `TEST_DB_USERNAME`, `TEST_DB_PASSWORD`), never `procureflow`.

## Working method
- One milestone at a time; stop for review after each.
- Add tests with each feature. Report failures and blockers honestly.
- Ask before committing, pushing, deleting files or installing system software.

## Commands (from `backend/`)
- Compile: `.\mvnw.cmd compile`
- Test (needs the DB variables set; MySQL tests are skipped without `TEST_DB_URL`): `.\mvnw.cmd test`
- Run: `.\mvnw.cmd spring-boot:run`

## Milestones
- [x] 1. Project initialisation (tests passed against local MySQL)
- [x] 2. Database schema, entities, repositories (all 10 tests passed against local MySQL; `schema.sql` is applied)
- [x] 3. Authentication and role-based authorisation (author reports local verification complete)
- [x] 4. Purchase request management: create, edit, view, submit (full Maven suite passed on the author's machine: 109 tests, 0 skipped)
- [ ] 5. Approval workflow and budget management: implemented, awaiting mentor verification. Maven verified (220 passed). The API verification must be rerun after the header fix (`.\scripts\run-api-verification.ps1`).
- [ ] 6. Frontend and integration: implemented; author reported 28/28 Playwright and 5/5 screenshots on the real stack. Lint clean, 91 Vitest tests, build succeeds.
- [ ] 7. Production readiness and Railway preparation: deployed; the author reports manual verification of the live application. Features are frozen.
- Later milestones: to be defined with the author.

## Frontend
- `frontend/src`: `api/` (only `client.js` calls `fetch`; `auth.js`, `requests.js`, `approvals.js`, `budgets.js`), `context/` (`AuthContext`, `ToastContext`), `hooks/useAsync.js`, `layouts/AppLayout.jsx`, `routes/guards.jsx`, `pages/`, `components/` (+ `ui/`, `charts/`), `utils/`, `styles/` (tokens, base, layout, components, pages), `test/`.
- Dev: `cd frontend; npm install; npm run dev` (port 5173). Vite proxies `/api` to `PROCUREFLOW_API_TARGET` (default `http://localhost:8080`, set in an uncommitted `.env.local`). Same-origin only: never add CORS or disable CSRF. Commands: `npm run lint`, `npm test`, `npm run build`.
- Auth: session cookie handled by the browser only; CSRF token in memory only (never in storage). Login = GET csrf, POST form with header, **fetch a fresh token**, GET me. 401 on an authenticated call ends the local session; 403 drops the cached token; mutations are never retried automatically. Passwords, tokens and session ids must never go to storage, logs or tests' fixtures.
- Money is integer paise as `BigInt` (`utils/money.js`); the client never sends an owner, department, status or total. Server totals are what the detail page shows.
- Routes: `/login`, `/dashboard`, `/requests`, `/requests/new`, `/requests/:id`, `/requests/:id/edit`, `/approvals` (Manager, Finance), `/budgets`, `/budget-history` (Finance), `*` = 404. Role guards only hide pages; the backend is the authority. `canDecide` in `utils/permissions.js` only decides which buttons to show.
- Approvals always send `expectedStatus` (the stage the person saw). Reject needs a reason. Success is shown only after a 200.
- Design rules: `design-system/procureflow/MASTER.md`; tokens in `styles/tokens.css`; IBM Plex Sans self-hosted via `@fontsource`. Redesigned 2026-12-16 (login illustration, sliding nav marker, finance hero, approver spotlight, budget preview in the final-approval dialog, list tables stack by container width); 90 Vitest tests, lint and build passed; browser-checked at 1440-375 px against a throwaway mock API only. Real-stack Playwright and screenshots not rerun since. `run-fullstack-verification.ps1 -ScreenshotsOnly` regenerates `docs/screenshots`.
- Tests mock `fetch`/API modules; mocks must never replace live data in the app. The throwaway mock API used for browser checks lived outside the repo.
- The author reported 28/28 Playwright and 5/5 screenshots against the real backend (2026-12-16, before the production changes).

## Full-stack verification (first real run done by the author; corrected run pending)
- First real run: Playwright 17 passed / 9 failed of 26, screenshots 5/5. Root causes (all test defects): history assertions assumed newest-first but the API is oldest-first (`ORDER BY acted_at ASC`; budget history is newest-first); CSRF assertion compared masked tokens by string (Spring returns a different masked string on each `GET /api/auth/csrf`, and a reload drops the in-memory token); ambiguous `getByText`. Fixed; suite is now 28 tests and has not been rerun. UI history is sorted by `utils/history.js` (time, then id). Backend tie-break on id proposed, not made.
- `scripts/run-fullstack-verification.ps1` (PS 5.1, ASCII only): hidden prompts for `TEST_DB_*` and the demo password; refuses a database not ending `_test`, port 8080 and busy ports; starts the backend on 8081 (seeding on, test DB only) and proves listener ownership with the same CIM parent-chain check as `run-api-verification.ps1`; sets `PROCUREFLOW_ISOLATED_TEST_APP=<port>:<pid>`; starts Vite on 5173 with `PROCUREFLOW_API_TARGET=http://localhost:8081` (a process variable, which beats `.env.local`) and `--strictPort`; runs Playwright (`E2E_DEMO_PASSWORD` from the process environment only); stops only the trees it started. Options `-Screenshots`, `-SkipTests -KeepRunning`, `-Browser chrome`. Guard behaviour (main DB name refused, port 8080 refused) was tested; the rest was not run because no credentials were available.
- `scripts/run-dev.ps1`: normal development on the MAIN database (8080 + 5173), `PROCUREFLOW_SEED_ENABLED=false`, never seeds, no tests.
- Playwright: `frontend/e2e` (`auth`, `employee`, `approvals`, `finance` specs, `screenshots.spec.js` only via `-Screenshots`), config `frontend/playwright.config.js` (system Edge/Chrome channel, workers 1, traces off because they would capture the typed password, no storage state). `e2e/global-setup.js` refuses to run without the isolation proof. Tests use unique titles and before/after budget differences, make requests through the API as setup, and never delete rows. Vitest ignores `e2e/`.
- Selectors were validated by the first real run (17 of 26 passed, the failures were not selector problems except one ambiguous locator, now precise); never weaken a business assertion to make a test pass.
- Money precision: the client keeps API money fields as exact source text (`JSON.parse` reviver `context.source`, `MONEY_FIELDS` in `api/client.js`), `toMinor` parses text exactly, and the client refuses to SEND more than 13 whole digits (JSON numbers are exact to about 15 digits). Larger amounts would need the API to accept decimal strings: an API change, not done.
- Screenshots: `docs/screenshots/*.png` are from the real stack (synthetic data, test DB); `docs/screenshots/mock/` is MOCK data. Reports go to `playwright-report/{e2e,screenshots}` (env `E2E_REPORT_DIR`, `E2E_RESULTS_DIR`). Never print CSRF tokens, session ids or passwords in assertions: compare tokens with booleans.
- Still not done: rerun of MySQL tests and browser tests after the production changes, the `-Production` run, the corrected API verification run, deployment.
- Second real run: 23 of 28 passed; the 5 approval failures were pagination (queue pages 8 rows, oldest first, and the test DB keeps earlier runs' requests). Fix: `findInQueue` / `expectAbsentFromQueue` in `frontend/e2e/helpers.js` search the queue by the exact unique title, then assert id and title on the single row. Any e2e lookup in a paged table must search first. Corrected run pending.
