-- Runs once, the first time the MySQL container starts with an empty data volume.
-- DATABASE PER SERVICE: each service gets its own schema and its own user, and cannot read the other's tables.
-- Services share data only through APIs and Kafka events, never through a shared table.

CREATE DATABASE IF NOT EXISTS ledger;
CREATE USER IF NOT EXISTS 'ledger'@'%' IDENTIFIED BY 'ledger';
GRANT ALL PRIVILEGES ON ledger.* TO 'ledger'@'%';

CREATE DATABASE IF NOT EXISTS orders;
CREATE USER IF NOT EXISTS 'orders'@'%' IDENTIFIED BY 'orders';
GRANT ALL PRIVILEGES ON orders.* TO 'orders'@'%';

CREATE DATABASE IF NOT EXISTS auth;
CREATE USER IF NOT EXISTS 'auth'@'%' IDENTIFIED BY 'auth';
GRANT ALL PRIVILEGES ON auth.* TO 'auth'@'%';

CREATE DATABASE IF NOT EXISTS strategies;
CREATE USER IF NOT EXISTS 'strategies'@'%' IDENTIFIED BY 'strategies';
GRANT ALL PRIVILEGES ON strategies.* TO 'strategies'@'%';

CREATE DATABASE IF NOT EXISTS options;
CREATE USER IF NOT EXISTS 'options'@'%' IDENTIFIED BY 'options';
GRANT ALL PRIVILEGES ON options.* TO 'options'@'%';

FLUSH PRIVILEGES;
