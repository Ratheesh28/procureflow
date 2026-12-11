-- ProcureFlow database schema (MySQL 8.0.16 or later, needed for CHECK constraints).
--
-- Apply manually, once, to an EMPTY database using an administrative account.
-- Select the target database first (in MySQL Workbench: double-click it, or run `USE procureflow;`).
-- The script only creates tables. Running it a second time fails with "table already exists"
-- and changes nothing.
--
-- All timestamps are stored in UTC.
-- Foreign keys have no ON DELETE clause, so MySQL refuses to delete a row that is still referenced.

CREATE TABLE departments (
    id   BIGINT       NOT NULL AUTO_INCREMENT,
    name VARCHAR(100) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_departments_name UNIQUE (name),
    CONSTRAINT chk_departments_name CHECK (CHAR_LENGTH(TRIM(name)) > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE users (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    full_name     VARCHAR(100) NOT NULL,
    email         VARCHAR(254) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role          VARCHAR(20)  NOT NULL,
    department_id BIGINT       NOT NULL,
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email),
    CONSTRAINT fk_users_department FOREIGN KEY (department_id) REFERENCES departments (id),
    CONSTRAINT chk_users_role CHECK (role IN ('EMPLOYEE', 'MANAGER', 'FINANCE')),
    INDEX idx_users_department (department_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE department_budgets (
    id               BIGINT         NOT NULL AUTO_INCREMENT,
    department_id    BIGINT         NOT NULL,
    allocated_amount DECIMAL(19, 2) NOT NULL DEFAULT 0.00,
    committed_amount DECIMAL(19, 2) NOT NULL DEFAULT 0.00,
    PRIMARY KEY (id),
    CONSTRAINT uk_department_budgets_department UNIQUE (department_id),
    CONSTRAINT fk_department_budgets_department FOREIGN KEY (department_id) REFERENCES departments (id),
    CONSTRAINT chk_budget_allocated_non_negative CHECK (allocated_amount >= 0),
    CONSTRAINT chk_budget_committed_non_negative CHECK (committed_amount >= 0),
    CONSTRAINT chk_budget_not_overcommitted CHECK (allocated_amount >= committed_amount)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE purchase_requests (
    id            BIGINT         NOT NULL AUTO_INCREMENT,
    title         VARCHAR(150)   NOT NULL,
    justification VARCHAR(2000)  NOT NULL,
    requester_id  BIGINT         NOT NULL,
    department_id BIGINT         NOT NULL,
    status        VARCHAR(20)    NOT NULL DEFAULT 'DRAFT',
    total_amount  DECIMAL(19, 2) NOT NULL DEFAULT 0.00,
    created_at    DATETIME(6)    NOT NULL,
    updated_at    DATETIME(6)    NOT NULL,
    submitted_at  DATETIME(6)    NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_purchase_requests_requester FOREIGN KEY (requester_id) REFERENCES users (id),
    CONSTRAINT fk_purchase_requests_department FOREIGN KEY (department_id) REFERENCES departments (id),
    CONSTRAINT chk_purchase_requests_status
        CHECK (status IN ('DRAFT', 'PENDING_MANAGER', 'PENDING_FINANCE', 'APPROVED', 'REJECTED')),
    CONSTRAINT chk_purchase_requests_total CHECK (total_amount >= 0),
    INDEX idx_purchase_requests_requester (requester_id),
    INDEX idx_purchase_requests_department_status (department_id, status),
    INDEX idx_purchase_requests_status (status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE purchase_request_items (
    id                  BIGINT         NOT NULL AUTO_INCREMENT,
    purchase_request_id BIGINT         NOT NULL,
    item_name           VARCHAR(150)   NOT NULL,
    quantity            INT            NOT NULL,
    unit_price          DECIMAL(19, 2) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_items_purchase_request FOREIGN KEY (purchase_request_id) REFERENCES purchase_requests (id),
    CONSTRAINT chk_items_quantity CHECK (quantity > 0),
    CONSTRAINT chk_items_unit_price CHECK (unit_price > 0),
    INDEX idx_items_purchase_request (purchase_request_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE approval_history (
    id                  BIGINT        NOT NULL AUTO_INCREMENT,
    purchase_request_id BIGINT        NOT NULL,
    acting_user_id      BIGINT        NOT NULL,
    action              VARCHAR(20)   NOT NULL,
    previous_status     VARCHAR(20)   NOT NULL,
    resulting_status    VARCHAR(20)   NOT NULL,
    comments            VARCHAR(1000) NULL,
    acted_at            DATETIME(6)   NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_approval_history_purchase_request
        FOREIGN KEY (purchase_request_id) REFERENCES purchase_requests (id),
    CONSTRAINT fk_approval_history_user FOREIGN KEY (acting_user_id) REFERENCES users (id),
    CONSTRAINT chk_approval_history_action CHECK (action IN ('SUBMIT', 'APPROVE', 'REJECT')),
    CONSTRAINT chk_approval_history_previous_status
        CHECK (previous_status IN ('DRAFT', 'PENDING_MANAGER', 'PENDING_FINANCE', 'APPROVED', 'REJECTED')),
    CONSTRAINT chk_approval_history_resulting_status
        CHECK (resulting_status IN ('DRAFT', 'PENDING_MANAGER', 'PENDING_FINANCE', 'APPROVED', 'REJECTED')),
    CONSTRAINT chk_approval_history_rejection_reason
        CHECK (action <> 'REJECT' OR (comments IS NOT NULL AND CHAR_LENGTH(TRIM(comments)) > 0)),
    INDEX idx_approval_history_request_time (purchase_request_id, acted_at),
    INDEX idx_approval_history_user (acting_user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

CREATE TABLE budget_adjustments (
    id                        BIGINT         NOT NULL AUTO_INCREMENT,
    department_budget_id      BIGINT         NOT NULL,
    acting_user_id            BIGINT         NOT NULL,
    previous_allocated_amount DECIMAL(19, 2) NOT NULL,
    new_allocated_amount      DECIMAL(19, 2) NOT NULL,
    reason                    VARCHAR(500)   NOT NULL,
    adjusted_at               DATETIME(6)    NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_budget_adjustments_budget
        FOREIGN KEY (department_budget_id) REFERENCES department_budgets (id),
    CONSTRAINT fk_budget_adjustments_user FOREIGN KEY (acting_user_id) REFERENCES users (id),
    CONSTRAINT chk_budget_adjustments_previous CHECK (previous_allocated_amount >= 0),
    CONSTRAINT chk_budget_adjustments_new CHECK (new_allocated_amount >= 0),
    CONSTRAINT chk_budget_adjustments_reason CHECK (CHAR_LENGTH(TRIM(reason)) > 0),
    INDEX idx_budget_adjustments_budget_time (department_budget_id, adjusted_at),
    INDEX idx_budget_adjustments_user (acting_user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
