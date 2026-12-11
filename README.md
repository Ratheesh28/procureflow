# ProcureFlow

Purchase Request Approval & Budget Management System (portfolio project).

## Status

### Implemented
- Spring Boot 4.1.3 project skeleton (Java 21, Maven Wrapper)
- MySQL connection configured through environment variables
- Spring Security on its default settings (every endpoint requires login; CSRF enabled)

There are no business features yet.

### Planned
- Roles: Employee, Manager, Finance
- Purchase requests: draft, submit, approve, reject
- Manager approval; additional Finance approval above INR 10,000
- Department budgets with safe concurrent commitment
- Approval and budget adjustment history
- Session-based login
- React frontend

## Prerequisites
- JDK 21
- MySQL 8 running locally with a database named `procureflow`

## 1. Create a database user (once)

Use a dedicated user that can only access the `procureflow` schema, not `root`.

Open the MySQL client (it prompts for your root password):

```powershell
& "C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe" -u root -p
```

Run this, replacing the placeholder with a strong password of your own:

```sql
CREATE USER 'procureflow_app'@'localhost' IDENTIFIED BY 'REPLACE_WITH_A_STRONG_PASSWORD';

GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES
    ON procureflow.* TO 'procureflow_app'@'localhost';

SHOW GRANTS FOR 'procureflow_app'@'localhost';
```

`DROP` is deliberately not granted. `CREATE` and `ALTER` are for creating tables in later milestones.

## 2. Set environment variables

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

## 3. Test and run

In the same PowerShell window:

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
