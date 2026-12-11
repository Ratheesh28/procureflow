# ProcureFlow

Purchase Request Approval & Budget Management System (portfolio project).

## Status

### Implemented
- Spring Boot 4.1.3 project skeleton (Java 21, Maven Wrapper)
- MySQL connection configured through environment variables
- Spring Security on its default settings (every endpoint requires login; CSRF enabled)
- Database schema ([backend/db/schema.sql](backend/db/schema.sql)), JPA entities, enums and repositories
- Persistence tests against a separate MySQL test database

There are no business features or API endpoints yet.

### Planned
- Role-based permissions: Employee, Manager, Finance
- Purchase requests: draft, submit, approve, reject
- Manager approval; additional Finance approval above INR 10,000
- Department budgets with safe concurrent commitment
- Approval and budget adjustment history
- Session-based login
- React frontend

## Database design

| Table | Holds | References |
|---|---|---|
| `departments` | Departments (unique name) | |
| `users` | Accounts: unique email, password hash, role | one department |
| `department_budgets` | Allocated and committed amounts | one department (unique) |
| `purchase_requests` | Requests with status, total and timestamps | requester, department |
| `purchase_request_items` | Line items | one purchase request |
| `approval_history` | Who submitted, approved or rejected, and when | purchase request, user |
| `budget_adjustments` | Who changed an allocation, from what to what, and why | budget, user |

The schema is written by hand and applied manually. Hibernate runs with `ddl-auto=validate`: it checks at startup that the tables match the entities and never changes them. The database also enforces key rules itself (for example, committed budget can never exceed allocated).

## Prerequisites
- JDK 21
- MySQL 8.0.16 or later running locally with a database named `procureflow`

## 1. Create a database user (once)

Use a dedicated user that can only access the `procureflow` schema, not `root`.

Open the MySQL client (it prompts for your root password):

```powershell
& "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe" -u root -p
```

Run this, replacing the placeholder with a strong password of your own:

```sql
CREATE USER 'procureflow_app'@'localhost' IDENTIFIED BY 'REPLACE_WITH_A_STRONG_PASSWORD';

GRANT SELECT, INSERT, UPDATE, DELETE
    ON procureflow.* TO 'procureflow_app'@'localhost';

SHOW GRANTS FOR 'procureflow_app'@'localhost';
```

The application can read and write rows but cannot create, alter or drop tables.

## 2. Create the tables (once)

In MySQL Workbench:

1. Connect with an administrative account (such as `root`).
2. In the **Schemas** panel, double-click `procureflow` so it appears in bold.
3. **File > Open SQL Script**, and choose `backend/db/schema.sql`.
4. Click the lightning-bolt button (**Execute**) with nothing selected, so the whole script runs.
5. Open a new query tab and run `SHOW TABLES FROM procureflow;`. You should see seven tables.

If it reports that a table already exists, the script has been applied before; nothing is changed.

## 3. Set environment variables

For the current PowerShell window only (the password is typed hidden and is not saved in command history):

```powershell
$env:DB_URL = "jdbc:mysql://localhost:3306/procureflow"
```

```powershell
$env:DB_USERNAME = "procureflow_app"
```

```powershell
$env:DB_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host 'DB password' -AsSecureString)).Password
```

Spring Boot does not read `.env` files by itself.

## 4. Create the test database (optional, once)

The persistence tests write data, so they use their own database and user. Without it they are reported as **skipped**.

In MySQL Workbench, as an administrator, run this with your own password:

```sql
CREATE DATABASE procureflow_test CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;

CREATE USER 'procureflow_test'@'localhost' IDENTIFIED BY 'REPLACE_WITH_A_DIFFERENT_PASSWORD';

GRANT SELECT, INSERT, UPDATE, DELETE
    ON procureflow_test.* TO 'procureflow_test'@'localhost';
```

Then apply `backend/db/schema.sql` as in step 2, this time double-clicking `procureflow_test` first.

In the PowerShell window you will test from:

```powershell
$env:TEST_DB_URL = "jdbc:mysql://localhost:3306/procureflow_test"
```

```powershell
$env:TEST_DB_USERNAME = "procureflow_test"
```

```powershell
$env:TEST_DB_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host 'Test DB password' -AsSecureString)).Password
```

The tests refuse to run unless the database name ends in `_test`, and roll back everything they write.

## 5. Test and run

In the same PowerShell window (the `DB_*` variables are needed even for tests, because the startup test connects to `procureflow` and validates its schema without writing to it):

```powershell
cd backend
```

```powershell
.\mvnw.cmd test
```

```powershell
.\mvnw.cmd spring-boot:run
```

The app starts on http://localhost:8080 and shows a Spring Security login page. The username is `user`; a temporary password is printed in the console at startup. Stop with `Ctrl+C`.

## IntelliJ IDEA
1. **File > Open**, select `backend/pom.xml`, choose **Open as Project**. (To see the root files too, open the `ProcureFlow` folder, then right-click `backend/pom.xml` > **Add as Maven Project**.)
2. **File > Project Structure > Project**: set the SDK to JDK 21.
3. Wait for Maven to finish importing.
4. Open `ProcureflowApplication` and click the green run arrow once. It fails because the variables are not set yet.
5. **Run > Edit Configurations > ProcureflowApplication > Environment variables**: add `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`. Leave "Store as project file" unticked so the password is not saved into a shareable file.
6. Run again.
