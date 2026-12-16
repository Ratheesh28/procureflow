-- First departments, budgets and users for a new production database. Synthetic data only.
--
-- 1. Copy this file to first-data.local.sql in the same folder (Git ignores *.local.sql).
-- 2. Replace every name, email and amount. For each user run .\scripts\new-password-hash.ps1 and paste
--    the result in place of PASTE_HASH. Emails must be lower case.
-- 3. Run it, read the two result tables at the end, then type COMMIT;  (or ROLLBACK; if anything is wrong).
--    Nothing is saved until you type COMMIT.
--
-- Who is needed for the approval flow: a manager in every department that raises requests (a manager
-- cannot approve their own request, so a second one is needed if managers raise requests too), and a
-- Finance user for amounts above INR 10,000.
--
-- Do not copy passwords, users or records from your local or test database.

START TRANSACTION;

INSERT INTO departments (name) VALUES ('IT'), ('HR');

INSERT INTO department_budgets (department_id, allocated_amount, committed_amount)
SELECT id, 500000.00, 0.00 FROM departments WHERE name = 'IT';
INSERT INTO department_budgets (department_id, allocated_amount, committed_amount)
SELECT id, 200000.00, 0.00 FROM departments WHERE name = 'HR';

-- role is EMPLOYEE, MANAGER or FINANCE.
INSERT INTO users (full_name, email, password_hash, role, department_id, active)
SELECT 'Example Employee', 'employee@example.com', 'PASTE_HASH', 'EMPLOYEE', id, TRUE FROM departments WHERE name = 'IT';
INSERT INTO users (full_name, email, password_hash, role, department_id, active)
SELECT 'Example Manager', 'manager@example.com', 'PASTE_HASH', 'MANAGER', id, TRUE FROM departments WHERE name = 'IT';
INSERT INTO users (full_name, email, password_hash, role, department_id, active)
SELECT 'Example Finance', 'finance@example.com', 'PASTE_HASH', 'FINANCE', id, TRUE FROM departments WHERE name = 'HR';

-- Check before committing: every row must show hash_looks_right = 1.
SELECT u.email, u.role, d.name AS department, u.password_hash LIKE '$2a$12$%' AS hash_looks_right
FROM users u JOIN departments d ON d.id = u.department_id ORDER BY u.id;

SELECT d.name, b.allocated_amount, b.committed_amount
FROM department_budgets b JOIN departments d ON d.id = b.department_id ORDER BY d.id;

-- Now type COMMIT; or ROLLBACK;
