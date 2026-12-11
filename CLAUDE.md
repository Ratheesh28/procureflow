# ProcureFlow

Purchase Request Approval & Budget Management System. Individual portfolio project; the author is learning Spring Boot, so work incrementally and keep code simple and explainable in an interview.

## Stack
Java 21, Spring Boot 4.1 (Web MVC, Data JPA/Hibernate, Security, Validation), MySQL 8, Maven, JUnit, Mockito. Frontend (later): React, Vite, JavaScript, plain CSS.

Do not introduce: JWT, Lombok, Docker, TypeScript, Redux, Kafka, Redis, microservices, or other unnecessary dependencies.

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

## Security restrictions
- Session-based authentication with CSRF protection. Never disable Spring Security or CSRF.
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
- Test (needs the DB variables set; persistence tests are skipped without `TEST_DB_URL`): `.\mvnw.cmd test`
- Run: `.\mvnw.cmd spring-boot:run`

## Milestones
- [x] 1. Project initialisation (tests passed against local MySQL)
- [x] 2. Database schema, entities, repositories (all 10 tests passed against local MySQL; `schema.sql` is applied)
- Later milestones: to be defined with the author.
