# Screenshots

Captured from the running application (React, Spring Boot and MySQL) using a test database and synthetic data.
No password, token or database detail appears in any image.

Rows titled `API-VERIFY` or `E2E` are records left in the test database by the automated verification runs.

## Regenerating

```powershell
.\scripts\run-fullstack-verification.ps1 -ScreenshotsOnly
```

This creates synthetic requests in the test database and overwrites the numbered images. For images without
verification records, have an administrator create a second empty database whose name ends in `_test` (for example
`procureflow_demo_test`), apply `backend/db/schema.sql` to it, give the test user SELECT, INSERT, UPDATE and DELETE
on it, and enter its URL when the script asks for the test database (or set `TEST_DB_URL`). Existing databases are
not changed.
