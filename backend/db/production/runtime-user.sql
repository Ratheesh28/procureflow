-- Creates the restricted account the hosted application uses. Run once, as the database administrator,
-- AFTER backend/db/schema.sql.
--
-- "railway" is the database name in Railway's MySQL template. Check the MYSQLDATABASE variable of your
-- MySQL service and replace the name below if it differs.
--
-- MySQL generates the password and shows it ONCE in the result. Copy it straight into the DB_PASSWORD
-- variable of the application service. Do not save it in a file or send it to anyone.
-- (If it happens to contain the two characters ${ then run ALTER USER ... IDENTIFIED BY RANDOM PASSWORD
-- again: Spring Boot would read them as a placeholder.)

CREATE USER 'procureflow_app'@'%' IDENTIFIED BY RANDOM PASSWORD REQUIRE SSL;

-- Read and write rows only: no creating, changing or dropping tables.
GRANT SELECT, INSERT, UPDATE, DELETE ON `railway`.* TO 'procureflow_app'@'%';

SHOW GRANTS FOR 'procureflow_app'@'%';
