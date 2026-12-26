#!/usr/bin/env bash
# One-off database initialisation that runs INSIDE Railway and reaches MySQL over the private network.
# It is not part of the application image. It prints what it finds and does, never a password.
#
# Required variables (set on the service that runs it, then removed again):
#   BOOTSTRAP_DB_HOST, BOOTSTRAP_DB_PORT, BOOTSTRAP_DB_NAME, BOOTSTRAP_ROOT_PASSWORD  (Railway references)
#   DB_PASSWORD              password to give procureflow_app (the application's own variable)
# Optional:
#   BOOTSTRAP_ACCOUNT_EMAILS, BOOTSTRAP_ACCOUNT_HASHES
#                            five addresses and five BCrypt hashes, comma separated, to create the demo accounts,
#                            in this order: IT employee, IT manager, second IT manager, HR manager, finance
#   BOOTSTRAP_RESET_APP_PASSWORD=yes  give an existing procureflow_app the password in DB_PASSWORD
set -euo pipefail

say() { echo "PF $*"; }
stop() { echo "PF_STOP $*"; exit 1; }

for name in BOOTSTRAP_DB_HOST BOOTSTRAP_DB_PORT BOOTSTRAP_DB_NAME BOOTSTRAP_ROOT_PASSWORD DB_PASSWORD; do
  [ -n "${!name:-}" ] || stop "$name is not set"
done
[[ "$BOOTSTRAP_DB_HOST" == *.railway.internal ]] || stop "the database host is not a Railway private address"
[ "$BOOTSTRAP_DB_NAME" = railway ] || stop "expected the database 'railway'"
[[ "$DB_PASSWORD" =~ ^[A-Za-z0-9-]{24,}$ ]] || stop "DB_PASSWORD is not a generated password (letters, digits, hyphen)"

connect() {
  mysql --no-defaults --protocol=TCP --host="$BOOTSTRAP_DB_HOST" --port="$BOOTSTRAP_DB_PORT" --ssl-mode=REQUIRED \
    --connect-timeout=10 --default-character-set=utf8mb4 --batch --raw --skip-column-names "$@" "$BOOTSTRAP_DB_NAME"
}
admin() { MYSQL_PWD="$BOOTSTRAP_ROOT_PASSWORD" connect --user=root "$@"; }
app() { MYSQL_PWD="$DB_PASSWORD" connect --user=procureflow_app "$@"; }
sql() { admin <<<"$1"; }

# A sleeping database is woken by the first connection, so give it time: up to three minutes.
attempt=1
until error=$(admin -e 'SELECT 1' 2>&1 >/dev/null); do
  [[ "$error" != *"Access denied"* ]] || stop "MySQL refused the administrator sign-in"
  [ "$attempt" -lt "${BOOTSTRAP_ATTEMPTS:-36}" ] || stop "MySQL did not answer after $attempt attempts: $error"
  say "waiting for MySQL (attempt $attempt)"
  attempt=$((attempt + 1))
  sleep 5
done
say "connected over the private network: MySQL $(sql 'SELECT VERSION();'), database $BOOTSTRAP_DB_NAME, attempt $attempt"

expected='approval_history budget_adjustments department_budgets departments purchase_request_items purchase_requests users'
tables() {
  sql "SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE();" | LC_ALL=C sort | tr '\n' ' ' | sed 's/ *$//'
}

found=$(tables)
say "before any change: tables [${found:-none}]"
if [ -z "$found" ]; then
  say "the database is empty: applying schema.sql"
  admin < "${BOOTSTRAP_SCHEMA:-/bootstrap/schema.sql}"
elif [ "$found" = "$expected" ]; then
  say "all seven tables already exist: schema.sql is not run again"
else
  stop "unexpected or partial schema. Nothing was changed."
fi
[ "$(tables)" = "$expected" ] || stop "the seven tables are not all there"
say "seven tables present"

failed=0
check() {
  actual=$(sql "$2")
  say "$1: $actual (expected $3)"
  [ "$actual" = "$3" ] || failed=1
}
constraints="SELECT COUNT(*) FROM information_schema.table_constraints WHERE constraint_schema = DATABASE() AND constraint_type ="
check "primary keys" "$constraints 'PRIMARY KEY';" 7
check "foreign keys" "$constraints 'FOREIGN KEY';" 9
check "unique constraints" "$constraints 'UNIQUE';" 3
check "check constraints" "$constraints 'CHECK';" 16
check "named indexes" "SELECT COUNT(DISTINCT table_name, index_name) FROM information_schema.statistics WHERE table_schema = DATABASE() AND LEFT(index_name, 4) = 'idx_';" 9
check "DECIMAL(19,2) money columns" "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND column_type = 'decimal(19,2)';" 6
[ "$failed" = 0 ] || stop "the tables do not match schema.sql"

# The application's own account: rows only, no schema or administrative privileges.
exists=$(sql "SELECT COUNT(*) FROM mysql.user WHERE user = 'procureflow_app' AND host = '%';")
if [ "$exists" = 0 ]; then
  sql "CREATE USER 'procureflow_app'@'%' IDENTIFIED BY '$DB_PASSWORD' REQUIRE SSL;"
  say "user procureflow_app: created"
else
  say "user procureflow_app: already exists"
fi
sql "GRANT SELECT, INSERT, UPDATE, DELETE ON \`railway\`.* TO 'procureflow_app'@'%';"
if ! app -e 'SELECT 1' >/dev/null 2>&1; then
  [ "${BOOTSTRAP_RESET_APP_PASSWORD:-}" = yes ] || stop "procureflow_app cannot sign in with DB_PASSWORD; its password was left unchanged"
  sql "ALTER USER 'procureflow_app'@'%' IDENTIFIED BY '$DB_PASSWORD' REQUIRE SSL;"
  say "user procureflow_app: password replaced"
fi
grants=$(sql "SHOW GRANTS FOR 'procureflow_app'@'%';")
while IFS= read -r grant; do say "grant: $grant"; done <<<"$grants"
[ "$(wc -l <<<"$grants")" -eq 2 ] || stop "procureflow_app has more privileges than expected"
grep -qF 'GRANT SELECT, INSERT, UPDATE, DELETE ON `railway`.* TO ' <<<"$grants" || stop "procureflow_app lacks the expected privileges"
say "signed in over TLS as $(app <<<"SELECT CURRENT_USER();")"

# Demo departments, budgets and users, only into an empty database and only when accounts are supplied.
counts() {
  sql "SELECT CONCAT((SELECT COUNT(*) FROM departments), ' ', (SELECT COUNT(*) FROM users), ' ', (SELECT COUNT(*) FROM department_budgets));"
}
if [ -n "${BOOTSTRAP_ACCOUNT_HASHES:-}" ]; then
  IFS=',' read -r -a hashes <<<"$BOOTSTRAP_ACCOUNT_HASHES"
  [ "${#hashes[@]}" -eq 5 ] || stop "expected five password hashes"
  IFS=',' read -r -a emails <<<"${BOOTSTRAP_ACCOUNT_EMAILS:-}"
  [ "${#emails[@]}" -eq 5 ] || stop "BOOTSTRAP_ACCOUNT_EMAILS needs five addresses"
  # The addresses go into SQL text, so only plain lower-case characters are accepted.
  for email in "${emails[@]}"; do
    [[ "$email" =~ ^[a-z0-9._-]+@[a-z0-9-]+(\.[a-z0-9-]+)+$ ]] || stop "an account address is not a plain lower-case e-mail address"
  done
  [ "$(printf '%s\n' "${emails[@]}" | LC_ALL=C sort -u | wc -l)" -eq 5 ] || stop "the account addresses must differ"
  for hash in "${hashes[@]}"; do
    [[ "$hash" =~ ^\$2a\$12\$[./A-Za-z0-9]{53}$ ]] || stop "a password hash is not BCrypt with cost 12"
  done
  if [ "$(counts)" != "0 0 0" ]; then
    say "accounts: departments, users or budgets already exist; left unchanged"
  else
    user() { # full name, email, hash, role, department
      echo "INSERT INTO users (full_name, email, password_hash, role, department_id, active) SELECT '$1', '$2', '$3', '$4', id, TRUE FROM departments WHERE name = '$5';"
    }
    budget() { # department, amount
      echo "INSERT INTO department_budgets (department_id, allocated_amount, committed_amount) SELECT id, $2, 0.00 FROM departments WHERE name = '$1';"
    }
    # One transaction: mysql stops at the first error, and nothing is saved without the COMMIT.
    admin <<<"$(
      echo "START TRANSACTION;"
      echo "INSERT INTO departments (name) VALUES ('IT'), ('HR');"
      budget IT 500000.00
      budget HR 200000.00
      user 'Demo Employee IT' "${emails[0]}" "${hashes[0]}" EMPLOYEE IT
      user 'Demo Manager IT' "${emails[1]}" "${hashes[1]}" MANAGER IT
      user 'Demo Second Manager IT' "${emails[2]}" "${hashes[2]}" MANAGER IT
      user 'Demo Manager HR' "${emails[3]}" "${hashes[3]}" MANAGER HR
      user 'Demo Finance' "${emails[4]}" "${hashes[4]}" FINANCE HR
      echo "COMMIT;"
    )"
    say "accounts: created"
  fi
fi
say "rows: departments, users, budgets = $(counts)"
report() { while IFS= read -r line; do [ -z "$line" ] || say "$1: $line"; done <<<"$(sql "$2")"; }
report account "SELECT CONCAT(u.email, ' | ', u.role, ' | ', d.name, ' | active ', u.active) FROM users u JOIN departments d ON d.id = u.department_id ORDER BY u.id;"
report budget "SELECT CONCAT(d.name, ': allocated ', b.allocated_amount, ', committed ', b.committed_amount) FROM department_budgets b JOIN departments d ON d.id = b.department_id ORDER BY d.id;"

# The stored password hashes are checked here, inside the database; they are never printed.
users=$(sql "SELECT COUNT(*) FROM users;")
if [ "$users" != 0 ]; then
  valid=$(sql "SELECT COUNT(*) FROM users WHERE CHAR_LENGTH(password_hash) = 60 AND BINARY LEFT(password_hash, 7) = '\$2a\$12\$';")
  distinct=$(sql "SELECT COUNT(DISTINCT password_hash) FROM users;")
  say "password hashes: $valid of $users are BCrypt cost 12, $distinct distinct"
  [ "$valid" = "$users" ] && [ "$distinct" = "$users" ] || stop "a stored password hash is not as expected"
  if [ -n "${BOOTSTRAP_ACCOUNT_HASHES:-}" ]; then
    matched=0
    for index in 0 1 2 3 4; do
      one=$(sql "SELECT COUNT(*) FROM users WHERE email = '${emails[$index]}' AND BINARY password_hash = '${hashes[$index]}';")
      matched=$((matched + one))
    done
    say "password hashes identical to the ones supplied, account by account: $matched of 5"
    [ "$matched" = 5 ] || stop "stored hashes differ from the supplied ones (accounts may predate this run)"
  fi
fi

echo "PF_BOOTSTRAP_OK"
