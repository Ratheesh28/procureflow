# Architecture

[Back to the README](../README.md) · [API](API.md) · [Deployment](DEPLOYMENT.md)

ProcureFlow is a layered monolith: one Spring Boot application and one MySQL database, with a React single-page
application served from the same origin.

## Layers

Base package: `com.procureflow` under `backend/src/main/java`.

| Package | Responsibility |
|---|---|
| `controller` | HTTP mapping and input validation only; no business rules |
| `service` | Business rules, authorisation checks and transaction boundaries |
| `repository` | Spring Data JPA interfaces, including the two locking queries |
| `entity` | JPA mappings and enums |
| `dto` | Request and response records; entities never leave the service layer |
| `security` | Security filter chain, session principal, password encoder, sign-in limit |
| `exception` | Business exceptions and their HTTP mapping |
| `config` | Page routes, production settings check, opt-in local demo data |

Key services:

| Service | Does |
|---|---|
| `CurrentUserService` | Re-reads the acting user (active, role, department) from the database for every business operation |
| `PurchaseRequestService` | Create, edit, read, submit, history; calculates totals; decides who may see a request |
| `ApprovalService` | Approval queues, approve, reject; commits budget on final approval |
| `BudgetService` | Read budgets, change allocations, adjustment history |

The frontend (`frontend/src`) mirrors this separation: `api/` is the only code that calls the server, `context/`
holds the signed-in user and notifications, `pages/` and `components/` render, and `utils/` holds money, validation
and workflow helpers. Route guards only hide pages; the backend decides what is allowed.

## Authentication

Spring Security's form login checks the email and password against the `users` table. The server keeps the user in
an HTTP session and the browser holds only the session ID cookie. There is no JWT.

```mermaid
sequenceDiagram
    participant B as Browser (React)
    participant S as Spring Security
    participant D as MySQL
    B->>S: GET /api/auth/csrf
    S-->>B: token (header name + value), session cookie
    B->>S: POST /api/auth/login (email, password, CSRF header)
    S->>S: check CSRF, then sign-in limit
    S->>D: load user by email
    S->>S: verify BCrypt hash, change session ID
    S-->>B: 200, new session cookie
    B->>S: GET /api/auth/csrf (the old token was discarded)
    S-->>B: new token
    B->>S: GET /api/auth/me
    S-->>B: id, name, email, role, department
```

The session holds a snapshot taken at sign-in, so it is never trusted on its own: each business operation reloads
the account. If it was deactivated, or its role or department changed, the session is ended (`401`).

## Request lifecycle

```mermaid
stateDiagram-v2
    [*] --> DRAFT: create
    DRAFT --> DRAFT: owner edits
    DRAFT --> PENDING_MANAGER: submit (budget checked, not reserved)
    PENDING_MANAGER --> APPROVED: manager approves, total <= 10000.00 (budget committed)
    PENDING_MANAGER --> PENDING_FINANCE: manager approves, total > 10000.00
    PENDING_FINANCE --> APPROVED: finance approves (budget committed)
    PENDING_MANAGER --> REJECTED: manager rejects with reason
    PENDING_FINANCE --> REJECTED: finance rejects with reason
    APPROVED --> [*]
    REJECTED --> [*]
```

A draft follows its owner's department; once submitted, the request's department is fixed, and that department's
budget pays for it.

## Database

```mermaid
erDiagram
    departments {
        bigint id PK
        varchar name UK
    }
    users {
        bigint id PK
        varchar full_name
        varchar email UK
        varchar password_hash
        varchar role
        bigint department_id FK
        boolean active
    }
    department_budgets {
        bigint id PK
        bigint department_id FK, UK
        decimal allocated_amount
        decimal committed_amount
    }
    purchase_requests {
        bigint id PK
        varchar title
        varchar justification
        bigint requester_id FK
        bigint department_id FK
        varchar status
        decimal total_amount
        datetime created_at
        datetime updated_at
        datetime submitted_at
    }
    purchase_request_items {
        bigint id PK
        bigint purchase_request_id FK
        varchar item_name
        int quantity
        decimal unit_price
    }
    approval_history {
        bigint id PK
        bigint purchase_request_id FK
        bigint acting_user_id FK
        varchar action
        varchar previous_status
        varchar resulting_status
        varchar comments
        datetime acted_at
    }
    budget_adjustments {
        bigint id PK
        bigint department_budget_id FK
        bigint acting_user_id FK
        decimal previous_allocated_amount
        decimal new_allocated_amount
        varchar reason
        datetime adjusted_at
    }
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

### Constraints

- Unique: department name, user email, `department_budgets.department_id` (at most one budget per department).
- `CHECK`: roles, statuses and actions are from fixed lists; amounts are not negative; quantity and unit price are
  positive; `allocated_amount >= committed_amount`; a `REJECT` history row must have a non-blank comment; an
  adjustment must have a reason.
- Foreign keys have no `ON DELETE` action, so a referenced row cannot be deleted.
- History entities are marked immutable in JPA. Only a request's items cascade (with orphan removal).

### Indexes

| Table | Index | Supports |
|---|---|---|
| `users` | `(department_id)` | Department lookups |
| `purchase_requests` | `(requester_id)` | "My requests" |
| `purchase_requests` | `(department_id, status)` | A manager's queue |
| `purchase_requests` | `(status)` | The finance queue |
| `purchase_request_items` | `(purchase_request_id)` | Loading items |
| `approval_history` | `(purchase_request_id, acted_at)`, `(acting_user_id)` | Request history |
| `budget_adjustments` | `(department_budget_id, adjusted_at)`, `(acting_user_id)` | Budget history |

The schema is handwritten ([schema.sql](../backend/db/schema.sql)) and applied manually by an administrator.
Hibernate runs with `ddl-auto=validate`: it checks that tables match the entities and never changes them.

## Transactions and locking

Approve, reject and allocation changes are each one `READ_COMMITTED` transaction that rolls back on any exception.
Final approval:

```mermaid
sequenceDiagram
    participant S as ApprovalService
    participant D as MySQL
    Note over S,D: one transaction
    S->>D: read the acting user
    S->>D: SELECT request FOR UPDATE
    S->>S: visibility, not own, stage, role, expectedStatus
    S->>D: SELECT budget FOR UPDATE
    S->>S: total <= allocated - committed
    S->>D: UPDATE budget (committed + total), UPDATE request (APPROVED)
    S->>D: INSERT approval_history
    S->>D: COMMIT (locks released)
```

- **Order: request row, then budget row.** Allocation changes lock only the budget row, using the same query, so
  nothing ever holds the budget while waiting for a request.
- The budget is **not loaded before it is locked**; otherwise Hibernate could keep a stale copy.
- `READ_COMMITTED` is used so that a transaction that waited for a lock then reads the latest rows, including items.
- Editing and submitting also lock the request row. Submission reads the budget without locking it, because it
  reserves nothing.
- A lock wait that times out, or a deadlock, becomes `409` "please try again". Nothing is retried automatically.

The order of checks determines which error a caller receives; it is listed in [API.md](API.md#order-of-checks) and
pinned by tests.

## Financial precision

- Java uses `BigDecimal`; columns are `DECIMAL(19,2)`; extra decimals are rejected, never rounded.
- Totals are calculated on the server from the stored items. Totals sent by a client are ignored.
- The browser works in integer paise (`BigInt`) and keeps API amounts as their exact source text.
- Limitation: because amounts travel as JSON numbers, the frontend refuses to send more than 13 whole digits.

## Production packaging

The multi-stage [Dockerfile](../Dockerfile) builds the React app with Node, packages it into the Spring Boot JAR with
Maven's `production` profile, and runs that JAR on a small Java 21 runtime as a non-root user. Spring Boot serves the
page routes and static files; `/api/**`, unknown paths and missing files are never answered with `index.html`.

## Trade-offs

| Decision | Why | Cost |
|---|---|---|
| Layered monolith | Simple to build, test and explain; one transaction covers status, budget and history | Scales as one unit |
| Server sessions, not JWT | Immediate sign-out and simple revocation for a same-origin app | Sessions are lost on restart; one instance |
| Pessimistic locks, not optimistic versions | Money must not be overspent, and waiting is better than failing under contention | Approvals for one department queue up |
| No reservation at submission | Matches the business rule; a pending request cannot block others | A request can be refused at final approval |
| In-memory sign-in limit | No extra infrastructure | Per instance, reset on restart |
| Handwritten SQL with validation | The schema is explicit and the app user needs no schema rights | Changes are applied by hand |
| Queues returned whole, paged in the browser | Small data volumes | Would need server paging at scale |
