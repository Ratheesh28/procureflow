<p align="center">
  <img src="docs/images/banner.svg" alt="ProcureFlow: Smarter procurement. Controlled spending." width="100%">
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Java-21-1f6feb?logo=openjdk&logoColor=white" alt="Java 21">
  <img src="https://img.shields.io/badge/Spring%20Boot-4.1-6db33f?logo=springboot&logoColor=white" alt="Spring Boot 4.1">
  <img src="https://img.shields.io/badge/React-19-087ea4?logo=react&logoColor=white" alt="React 19">
  <img src="https://img.shields.io/badge/MySQL-8-00618a?logo=mysql&logoColor=white" alt="MySQL 8">
  <img src="https://img.shields.io/badge/Vitest-91%20passed-2ea44f" alt="Vitest: 91 passed">
  <img src="https://img.shields.io/badge/Playwright%20(packaged%20JAR)-32%20passed-2ea44f" alt="Playwright against the packaged JAR: 32 passed">
  <a href="https://procureflow-app-production.up.railway.app"><img src="https://img.shields.io/badge/live%20demo-Railway-2ea44f" alt="Live demo on Railway"></a>
</p>

ProcureFlow is a full-stack **purchase request approval and department budget system**. Employees raise requests,
managers and finance approve them in the right order, and a department's budget is committed **exactly once** and
**never overspent**, even when two approvals arrive at the same moment.

It is an individual portfolio project built with Java, Spring Boot, MySQL and React.

**Live:** [procureflow-app-production.up.railway.app](https://procureflow-app-production.up.railway.app). It runs on Railway's Free plan and sleeps when idle,
so the first visit can take about 45 seconds and may show an error once; reload the page. Demo accounts are not
published.

**Contents:** [Problem](#the-problem) · [Highlights](#highlights) · [Roles](#features-by-role) ·
[Screenshots](#screenshots) · [Architecture](#architecture) · [Workflow](#approval-workflow) ·
[Consistency](#financial-consistency-and-concurrency) · [Database](#database-design) · [Stack](#technology-stack) ·
[API](#api-overview) · [Run it](#run-it-locally) · [Testing](#testing) · [Deployment](#deployment) ·
[Security](#security) · [Learning](#what-this-project-demonstrates)

## The problem

When purchases are requested over chat, email or spreadsheets:

| Problem | How ProcureFlow addresses it |
|---|---|
| Requests arrive in no standard form | A request has a title, a justification and priced line items; the server calculates the total |
| Approval is manual and easy to bypass | A fixed route enforced by the server: Manager, then Finance above INR 10,000; nobody approves their own request |
| Nobody can see what a department has left | Allocated, committed and available amounts per department, with dashboards |
| Two approvals can spend the same money | The budget row is locked while it is checked and updated |
| No trustworthy record of who decided what | Append-only approval history and budget adjustment history |

## Highlights

This is more than create, read, update and delete:

- **Role-based workflow** with sequential approval, mandatory rejection reasons and no self-approval.
- **Transactional budgets**: status, budget and audit history change together or not at all.
- **Concurrency protection**: pessimistic database locks in a fixed order, tested with competing threads against MySQL.
- **Exactly-once commitment** of a request's total: a repeated or stale approval is refused.
- **Session security**: BCrypt, CSRF protection, method-level authorisation, sign-in rate limiting, security headers.
- **Money without floating point**: `BigDecimal` in Java, `DECIMAL(19,2)` in MySQL, integer paise in the browser.
- **Tested at several levels**: unit, web-layer, MySQL integration, component and real-browser tests.
- **Ready to package**: one application serves the React build and the API, with a multi-stage Dockerfile.

Payments and purchase orders are deliberately out of scope.

## Features by role

Every permission is enforced on the server; the interface only hides what a role cannot use.

| | Employee | Manager | Finance |
|---|:---:|:---:|:---:|
| Create, edit and submit **own** purchase requests | ✅ | ✅ | ✅ |
| Follow own requests with timeline and history | ✅ | ✅ | ✅ |
| Read others' submitted requests | ❌ | own department | all departments |
| Approve or reject | ❌ | manager stage, own department | finance stage, any department |
| See budgets | own department | own department | all departments |
| Change a budget allocation (with a reason) | ❌ | ❌ | ✅ |
| Read budget adjustment history | ❌ | ❌ | ✅ |

**Employee:** a dashboard of own requests by status, the department's budget, a request builder with up to 50 line
items, drafts that stay editable until submitted.

**Manager:** everything above, plus an approval queue for their department with the value and age of what is
waiting, and approve (with optional comments) or reject (with a reason).

**Finance:** everything an employee has, plus the finance approval queue, organisation-wide budget figures and
charts, allocation changes and their audit trail. Finance cannot skip the manager's step.

## Screenshots

Captured from the running application (React, Spring Boot and MySQL) with synthetic data in a test database.

<p align="center">
  <img src="docs/screenshots/01-login.png" alt="Sign-in page with an illustration of the approval route" width="90%">
</p>

| Finance dashboard | Employee dashboard |
|---|---|
| ![Finance dashboard with budget totals and department charts](docs/screenshots/08-finance-dashboard.png) | ![Employee dashboard with request statistics and department budget](docs/screenshots/02-employee-dashboard.png) |

| Purchase request builder | Approval timeline and history |
|---|---|
| ![Request builder with line items and live total](docs/screenshots/04-request-builder.png) | ![Request detail with approval workflow timeline](docs/screenshots/05-request-details-timeline.png) |

| Manager dashboard | Approval queue |
|---|---|
| ![Manager dashboard with requests awaiting approval](docs/screenshots/15-manager-dashboard.png) | ![Approval queue with approve and reject actions](docs/screenshots/06-manager-approval-queue.png) |

| Department budgets | Allocation change |
|---|---|
| ![Department budgets with committed and available amounts](docs/screenshots/09-department-budgets.png) | ![Dialog for changing a department's allocation](docs/screenshots/10-budget-allocation-dialog.png) |

<sub>Rows titled <code>API-VERIFY</code> or <code>E2E</code> are records left by the automated verification runs.</sub>

**Mobile**

<p align="center">
  <img src="docs/screenshots/12-mobile-dashboard.png" alt="Mobile dashboard" width="30%">
  <img src="docs/screenshots/13-mobile-navigation.png" alt="Mobile navigation drawer" width="30%">
  <img src="docs/screenshots/14-mobile-request-details.png" alt="Mobile request detail" width="30%">
</p>

More images: [docs/screenshots](docs/screenshots).

## Architecture

A layered monolith. The browser talks to one origin; there are no CORS rules.

```mermaid
flowchart TB
    UI["React 19 single-page app<br/>(in the browser)"]
    subgraph APP["Spring Boot application"]
        SEC["Spring Security<br/>session · CSRF · roles · sign-in limit"]
        CTL["REST controllers<br/>validation, DTOs"]
        SVC["Services<br/>business rules · @Transactional"]
        REPO["Spring Data JPA repositories"]
        ORM["Hibernate"]
    end
    DB[("MySQL 8")]
    UI -->|"JSON under /api, session cookie + CSRF header"| SEC
    SEC --> CTL --> SVC --> REPO --> ORM --> DB
```

Development and production differ only in who serves the frontend:

```mermaid
flowchart LR
    subgraph DEV["Development"]
        B1["Browser"] --> V["Vite dev server :5173"]
        V -->|"proxies /api"| S1["Spring Boot :8080"]
        S1 --> M1[("Local MySQL")]
    end
    subgraph PROD["Production (Railway)"]
        B2["Browser"] -->|"HTTPS"| S2["Docker container:<br/>Spring Boot serves React build + API"]
        S2 -->|"private network"| M2[("MySQL service")]
    end
```

Details, sequence diagrams and trade-offs: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Approval workflow

```mermaid
flowchart TD
    D["DRAFT"] -->|"owner submits"| S{"Total within<br/>available budget?"}
    S -->|"no: stays a draft"| D
    S -->|"yes: nothing reserved"| PM["PENDING_MANAGER"]
    PM -->|"Manager rejects with a reason"| R["REJECTED"]
    PM -->|"Manager approves"| T{"Total above<br/>INR 10,000?"}
    T -->|"yes: nothing committed"| PF["PENDING_FINANCE"]
    T -->|"no"| C1{"Still within<br/>available budget?"}
    PF -->|"Finance rejects with a reason"| R
    PF -->|"Finance approves"| C2{"Still within<br/>available budget?"}
    C1 -->|"yes: budget committed"| A["APPROVED"]
    C2 -->|"yes: budget committed"| A
    C1 -->|"no: stays pending"| PM
    C2 -->|"no: stays pending"| PF
```

- A total of **exactly INR 10,000.00** needs only the manager; INR 10,000.01 also needs Finance.
- **Available = allocated − committed.** Pending requests reserve nothing, so the budget is checked again at final
  approval. If it no longer fits, the request stays where it is and no approval is recorded.
- `APPROVED` and `REJECTED` are final.

## Financial consistency and concurrency

Suppose a department has INR 1,000 left and two INR 600 requests are approved at the same instant. Without care,
both read "1,000 available" and both commit. ProcureFlow prevents this:

1. Approval, rejection and allocation changes each run in **one database transaction** (`READ_COMMITTED`).
2. The **request row is locked first** (`SELECT ... FOR UPDATE`), so one request cannot be decided twice at once.
3. For a final approval the department's **budget row is locked second**, and the figures are read from that locked
   row. The second approval waits, then sees the first one's result.
4. The **lock order is always request, then budget**, which avoids the two waiting on each other. Allocation changes
   lock only the budget row, with the same query.
5. Each approval states the stage the approver saw (`expectedStatus`). A repeated or stale click gets `409`, so a
   total is **committed exactly once**.
6. Status, budget and history are written in that same transaction. If the history row cannot be saved, the status
   and budget changes are **rolled back**.
7. A database `CHECK` constraint also refuses `committed > allocated`, as a last line of defence.

These guarantees are those of a single MySQL database; there is no distributed processing here. The behaviour is
covered by integration tests that hold a lock and release competing threads against real MySQL
(`ApprovalMySqlTests`).

## Database design

```mermaid
erDiagram
    departments ||--o{ users : "has"
    departments ||--o| department_budgets : "has"
    departments ||--o{ purchase_requests : "charged to"
    users ||--o{ purchase_requests : "raises"
    purchase_requests ||--o{ purchase_request_items : "contains"
    purchase_requests ||--o{ approval_history : "records"
    users ||--o{ approval_history : "acts in"
    department_budgets ||--o{ budget_adjustments : "records"
    users ||--o{ budget_adjustments : "makes"
```

Seven tables, written by hand in [backend/db/schema.sql](backend/db/schema.sql). Unique email and department names,
at most one budget per department, `CHECK` constraints on roles, statuses, amounts and rejection reasons, and foreign
keys that refuse to delete referenced rows. Columns and indexes are listed in
[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md#database).

## Technology stack

| Area | Technology | Used for |
|---|---|---|
| Language | Java 21 | Backend |
| Framework | Spring Boot 4.1 (Web MVC, Validation, Actuator) | REST API, input validation, health check |
| Security | Spring Security, BCrypt | Sessions, CSRF, roles, password hashing |
| Persistence | Spring Data JPA, Hibernate | Entities, queries, row locks |
| Database | MySQL 8 | Data and constraints |
| Build | Maven (wrapper), Vite | Backend and frontend builds |
| Frontend | React 19, JavaScript, React Router | Single-page interface |
| UI | Custom CSS, Lucide, Recharts, IBM Plex Sans (self-hosted) | Layout, icons, charts, type |
| Testing | JUnit, Mockito, MockMvc, Vitest, Testing Library, Playwright | See [Testing](#testing) |
| Scripting | PowerShell | Run and verification scripts |
| Container | Docker (multi-stage) | Packaging for deployment |
| Hosting | Railway | Application and MySQL services |

## API overview

| Area | Endpoints |
|---|---|
| Authentication | `GET /api/auth/csrf`, `POST /api/auth/login`, `GET /api/auth/me`, `POST /api/auth/logout` |
| Purchase requests | `POST/GET /api/requests`, `GET/PUT /api/requests/{id}`, `POST /api/requests/{id}/submit` |
| Approvals | `GET /api/approvals/pending`, `POST /api/requests/{id}/approve`, `POST /api/requests/{id}/reject` |
| Budgets | `GET /api/budgets`, `GET /api/budgets/{departmentId}`, `PUT /api/budgets/{departmentId}/allocation` |
| Audit history | `GET /api/requests/{id}/history`, `GET /api/budgets/{departmentId}/history` |
| Health | `GET /actuator/health/readiness` |

Payloads, roles, status codes and the CSRF sequence: [docs/API.md](docs/API.md).

## Run it locally

Commands are for **Windows PowerShell**, run from the project root unless stated.

**Prerequisites:** JDK 21, Node.js 22.12 or later (developed with 26; the Docker build uses 24), MySQL 8.0.16 or
later, Git.

### 1. Clone

```powershell
git clone https://github.com/Ratheesh28/procureflow.git ProcureFlow
```

### 2. Create the database and a limited user (once)

In MySQL, as an administrator, with your own password in place of the placeholder:

```sql
CREATE DATABASE procureflow CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
CREATE USER 'procureflow_app'@'localhost' IDENTIFIED BY 'REPLACE_WITH_A_STRONG_PASSWORD';
GRANT SELECT, INSERT, UPDATE, DELETE ON procureflow.* TO 'procureflow_app'@'localhost';
```

Then run [backend/db/schema.sql](backend/db/schema.sql) once against `procureflow` (for example in MySQL Workbench).
The application user cannot create, alter or drop tables, and Hibernate only validates the schema.

### 3. Set the connection (current window only)

```powershell
$env:DB_URL = "jdbc:mysql://localhost:3306/procureflow"
```

```powershell
$env:DB_USERNAME = "procureflow_app"
```

```powershell
$env:DB_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host 'DB password' -AsSecureString)).Password
```

### 4. Create demo users (local development only)

Choose a password of at least 12 characters. All demo users get it, so **never do this on a shared or deployed
system**.

```powershell
$env:SEED_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host 'Demo user password' -AsSecureString)).Password
```

```powershell
cd backend
```

```powershell
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--procureflow.seed.enabled=true"
```

When the log says `Development demo data is in place`, stop with `Ctrl+C`. This creates two departments with budgets
and eight users at `@procureflow.example`: `employee.it`, `manager1.it`, `manager2.it`, `employee.hr`, `manager.hr`,
`manager2.hr`, `finance`, `finance2`.

Return to the project root:

```powershell
cd ..
```

### 5. Start the application

The simplest way is one script, which starts the backend (port 8080) and the frontend (port 5173) and asks for any
missing database value:

```powershell
.\scripts\run-dev.ps1
```

Then open `http://localhost:5173`. To start the two parts yourself instead, run `.\mvnw.cmd spring-boot:run` in
`backend`, and `npm install` then `npm run dev` in `frontend`.

### 6. Build and run the production JAR (optional)

This builds the React app and packages it inside the Spring Boot JAR:

```powershell
.\scripts\build-production.ps1
```

```powershell
java -jar backend\target\procureflow.jar
```

Open `http://localhost:8080`. To try the `prod` profile with HTTPS on your machine, against the test database
described below:

```powershell
.\scripts\run-fullstack-verification.ps1 -Production -SkipTests -KeepRunning
```

## Testing

| Level | Tools | Database and browser | Last confirmed result |
|---|---|---|---|
| Backend unit, web-layer and security | JUnit, Mockito, MockMvc | No database (mocked) | 223 passed, 0 failed (17 Dec 2026) |
| Backend integration, including concurrency | JUnit, real MySQL | `_test` database | Run with `run-tests.ps1` (see note) |
| Frontend | Vitest, Testing Library | Mocked API | 91 passed; lint and build clean (17 Dec 2026) |
| End to end | Playwright | Real Spring Boot, MySQL and browser | 28 passed |
| End to end, packaged JAR with `prod` over HTTPS | Playwright | Real Spring Boot, MySQL and browser | 32 passed (17 Dec 2026) |
| API over real HTTP | PowerShell scripts | `_test` database | Run with `run-api-verification.ps1` |

The backend suite has 252 tests; 29 of them need MySQL. The last recorded run that included them had 221 tests with
0 failures, before the production-readiness tests were added. The end-to-end rows are two separate runs of
overlapping scenarios, not totals to add together.

Database tests and browser tests write data, so they use a separate database whose name ends in `_test`. Create
`procureflow_test` like the main database (with its own user and the same schema), then:

```powershell
.\scripts\run-tests.ps1
```

```powershell
.\scripts\run-fullstack-verification.ps1
```

```powershell
.\scripts\run-fullstack-verification.ps1 -Production
```

```powershell
.\scripts\run-api-verification.ps1
```

The scripts ask for passwords without displaying them, refuse a database that does not end in `_test`, and stop only
what they started. Frontend checks, from `frontend/`: `npm run lint`, `npm test`, `npm run build`.

## Deployment

The application is deployed at [procureflow-app-production.up.railway.app](https://procureflow-app-production.up.railway.app):

```mermaid
flowchart LR
    G["GitHub repository"] -->|"builds the Dockerfile"| A["Railway application service<br/>(one HTTPS address)"]
    A -->|"private network"| M[("Railway MySQL service<br/>persistent volume")]
```

Railway builds the Docker image from the `main` branch. MySQL has no public address; the tables, the restricted
database user and the demo accounts were created by a one-off job inside Railway's private network
([deploy/db-bootstrap](deploy/db-bootstrap/bootstrap.sh)).

Checked on the live site on 2026-12-26: HTTPS with HSTS, a `Secure` `HttpOnly` session cookie, refusal of requests
without a CSRF token and of anonymous API calls, page refresh on application routes, all scripts, styles and fonts,
and the database readiness check. The author has also verified the live application manually.

**Free plan limits:** the services sleep when idle (slow first visit, and everyone signs in again), the application
uses about 430 MB of its 512 MB, and the monthly credit is small. The full guide is in
[docs/DEPLOYMENT.md](docs/DEPLOYMENT.md).

## Security

- Passwords stored as BCrypt hashes (cost 12); the hash is removed from the session after sign-in.
- Server-side sessions in an `HttpOnly`, `SameSite=Lax` cookie (`Secure` in production); 30-minute inactivity timeout.
- CSRF token required on every change, including sign-in and sign-out.
- Role checks on service methods, and the acting account is re-read from the database for each business operation.
- Requests you may not see answer exactly like requests that do not exist.
- Sign-in attempts are limited per client and account (`429` with `Retry-After`).
- Content Security Policy without `unsafe-inline`, HSTS over HTTPS, no-referrer and Permissions-Policy headers.
- The production profile refuses to start with missing or unsafe database settings.
- The database user can only read and write rows. Credentials come from environment variables.

**Limitations:** the sign-in limit and sessions are held in memory, so they suit a single instance and reset on
restart. There is no user-management screen, password reset or multi-factor authentication. The project has not had
an independent security audit.

## What this project demonstrates

- Java backend development and a layered Spring Boot architecture
- REST API design with validation and consistent error responses
- Relational modelling, constraints and indexes
- Session authentication and role-based authorisation
- Transaction management and concurrent database access
- React frontend development with accessible, responsive layouts
- Automated testing from unit tests to a real browser
- Preparing an application for containers and cloud hosting

## Project layout

```text
backend/    Spring Boot application, schema and tests
frontend/   React application, component tests and Playwright tests
docs/       Architecture, API, deployment guide, screenshots
scripts/    PowerShell scripts to run, build and verify
Dockerfile  Multi-stage production image
```

## Author

Ratheesh Kumar, B.E. Computer Science and Engineering (IoT).
