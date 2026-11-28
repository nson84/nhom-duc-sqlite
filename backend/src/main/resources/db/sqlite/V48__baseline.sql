-- SQLite V48 baseline. Decimal values are retained as exact text.
CREATE TABLE `admin_users` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `username` varchar(80) NOT NULL,
    `role` varchar(30) NOT NULL DEFAULT 'ADMIN',
    `shop_code` varchar(30) DEFAULT NULL,
    `password_hash` varchar(255) NOT NULL,
    `is_active` tinyint(1) NOT NULL DEFAULT '1',
    `must_change_password` tinyint(1) NOT NULL DEFAULT '1',
    `last_login_at` datetime(3) DEFAULT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `historical_username` varchar(80) DEFAULT NULL,
    CONSTRAINT `uq_admin_username` UNIQUE (`username`),
    CONSTRAINT `chk_admin_role` CHECK ((`role` in ('ADMIN','DISTRIBUTION','MANUFACTURING'))),
    CONSTRAINT `chk_admin_shop_code` CHECK ((((`role` = 'ADMIN') and (`shop_code` is null)) or ((`role` = 'DISTRIBUTION') and (`shop_code` = 'DISTRIBUTION')) or ((`role` = 'MANUFACTURING') and (`shop_code` = 'MANUFACTURING')))),
    CONSTRAINT `chk_historical_actor_inactive` CHECK (((`historical_username` is null) or ((`is_active` = false) and (`password_hash` = '!HISTORICAL_ACTOR'))))
);

CREATE TABLE `app_settings` (
    `setting_key` varchar(100) NOT NULL,
    `setting_value` text,
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    PRIMARY KEY (`setting_key`)
);

CREATE TABLE `attendance_day_locks` (
    `work_date` date NOT NULL,
    `locked_at` datetime(3) NOT NULL,
    `locked_by_admin_id` bigint DEFAULT NULL,
    PRIMARY KEY (`work_date`),
    CONSTRAINT `fk_day_lock_admin` FOREIGN KEY (`locked_by_admin_id`) REFERENCES `admin_users` (`id`)
);

CREATE TABLE `attendance_policies` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `effective_from` date NOT NULL,
    `effective_to` date DEFAULT NULL,
    `standard_start_time` time NOT NULL DEFAULT '08:00:00',
    `standard_end_time` time NOT NULL DEFAULT '17:00:00',
    `break_minutes` int NOT NULL DEFAULT '60',
    `late_grace_minutes` int NOT NULL DEFAULT '0',
    `early_leave_grace_minutes` int NOT NULL DEFAULT '0',
    `rounding_minutes` int NOT NULL DEFAULT '1',
    `half_day_threshold_hours` DECIMAL_TEXT(8,2) COLLATE decimal_text NOT NULL DEFAULT '4.00' CHECK (decimal_fits(`half_day_threshold_hours`, 8, 2)),
    `full_day_credited_days` DECIMAL_TEXT(5,2) COLLATE decimal_text NOT NULL DEFAULT '1.00' CHECK (decimal_fits(`full_day_credited_days`, 5, 2)),
    `half_day_credited_days` DECIMAL_TEXT(5,2) COLLATE decimal_text NOT NULL DEFAULT '0.50' CHECK (decimal_fits(`half_day_credited_days`, 5, 2)),
    `overnight_shift_allowed` tinyint(1) NOT NULL DEFAULT '1',
    `notes` varchar(500) DEFAULT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `chk_attendance_policy_dates` CHECK (((`effective_to` is null) or (`effective_to` >= `effective_from`))),
    CONSTRAINT `chk_attendance_policy_values` CHECK (((`break_minutes` >= 0) and (`late_grace_minutes` >= 0) and (`early_leave_grace_minutes` >= 0) and (`rounding_minutes` >= 1) and (decimal_compare(`half_day_threshold_hours`, '0') >= 0) and (decimal_compare(`full_day_credited_days`, '0') >= 0) and (decimal_compare(`half_day_credited_days`, '0') >= 0)))
);

CREATE TABLE `attendance_records` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `employee_id` bigint NOT NULL,
    `work_date` date NOT NULL,
    `attendance_status` varchar(30) NOT NULL DEFAULT 'UNMARKED',
    `morning_present` tinyint(1) NOT NULL DEFAULT '0',
    `afternoon_present` tinyint(1) NOT NULL DEFAULT '0',
    `clock_in` datetime(3) DEFAULT NULL,
    `clock_out` datetime(3) DEFAULT NULL,
    `worked_hours` DECIMAL_TEXT(8,3) COLLATE decimal_text NOT NULL DEFAULT '0.000' CHECK (decimal_fits(`worked_hours`, 8, 3)),
    `credited_days` DECIMAL_TEXT(5,2) COLLATE decimal_text NOT NULL DEFAULT '0.00' CHECK (decimal_fits(`credited_days`, 5, 2)),
    `late_minutes` int NOT NULL DEFAULT '0',
    `early_leave_minutes` int NOT NULL DEFAULT '0',
    `notes` varchar(500) DEFAULT NULL,
    `pay_rate_id` bigint DEFAULT NULL,
    `daily_rate_snapshot` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`daily_rate_snapshot`, 19, 4)),
    `bonus_amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`bonus_amount`, 19, 4)),
    `bonus_notes` varchar(500) DEFAULT NULL,
    `is_locked` tinyint(1) NOT NULL DEFAULT '0',
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `uq_attendance_employee_date` UNIQUE (`employee_id`,`work_date`),
    CONSTRAINT `fk_attendance_employee` FOREIGN KEY (`employee_id`) REFERENCES `employees` (`id`),
    CONSTRAINT `fk_attendance_pay_rate` FOREIGN KEY (`pay_rate_id`) REFERENCES `employee_pay_rates` (`id`),
    CONSTRAINT `chk_attendance_bonus` CHECK ((decimal_compare(`bonus_amount`, '0') >= 0)),
    CONSTRAINT `chk_attendance_hours` CHECK (((decimal_compare(`worked_hours`, '0') >= 0) and (decimal_compare(`credited_days`, '0') >= 0) and (`late_minutes` >= 0) and (`early_leave_minutes` >= 0))),
    CONSTRAINT `chk_attendance_status` CHECK ((`attendance_status` in ('UNMARKED','PRESENT','HALF_DAY','ABSENT','PAID_LEAVE','UNPAID_LEAVE','HOLIDAY')))
);

CREATE TABLE `audit_logs` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `admin_user_id` bigint DEFAULT NULL,
    `action` varchar(100) NOT NULL,
    `entity_type` varchar(100) NOT NULL,
    `entity_id` varchar(100) DEFAULT NULL,
    `description` text,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `fk_audit_admin` FOREIGN KEY (`admin_user_id`) REFERENCES `admin_users` (`id`) ON DELETE SET NULL
);

CREATE TABLE `backup_logs` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `backup_path` varchar(1000) DEFAULT NULL,
    `started_at` datetime(3) NOT NULL,
    `completed_at` datetime(3) DEFAULT NULL,
    `status` varchar(20) NOT NULL,
    `file_size_bytes` bigint DEFAULT NULL,
    `checksum_sha256` varchar(64) DEFAULT NULL,
    `error_message` text,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `chk_backup_status` CHECK ((`status` in ('RUNNING','SUCCESS','FAILED','PRUNED')))
);

CREATE TABLE `bank_receiving_accounts` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `label` varchar(100) NOT NULL,
    `bank_bin` varchar(6) NOT NULL,
    `account_no` varchar(19) NOT NULL,
    `account_name` varchar(100) NOT NULL DEFAULT '',
    `image_path` mediumtext,
    `is_default` tinyint(1) NOT NULL DEFAULT '0',
    `sort_order` int NOT NULL DEFAULT '0',
    `created_at` timestamp NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` timestamp NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `uq_bank_account_no_bin` UNIQUE (`bank_bin`,`account_no`)
);

CREATE TABLE `category_purchase_prices` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `category_id` bigint NOT NULL,
    `effective_from` date NOT NULL,
    `effective_to` date DEFAULT NULL,
    `price_per_base` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`price_per_base`, 19, 6)),
    `note` varchar(500) DEFAULT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `selling_price_kg` DECIMAL_TEXT(19,4) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`selling_price_kg`, 19, 4)),
    `selling_price_ta` DECIMAL_TEXT(19,4) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`selling_price_ta`, 19, 4)),
    `selling_price_ton` DECIMAL_TEXT(19,4) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`selling_price_ton`, 19, 4)),
    CONSTRAINT `fk_cat_purchase_price_category` FOREIGN KEY (`category_id`) REFERENCES `product_categories` (`id`),
    CONSTRAINT `chk_cat_purchase_price_amount` CHECK ((decimal_compare(`price_per_base`, '0') >= 0)),
    CONSTRAINT `chk_cat_purchase_price_dates` CHECK (((`effective_to` is null) or (`effective_to` >= `effective_from`)))
);

CREATE TABLE `customer_leads` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `full_name` varchar(150) NOT NULL,
    `phone` varchar(30) NOT NULL,
    `email` varchar(150) DEFAULT NULL,
    `message` varchar(1000) DEFAULT NULL,
    `request_type` varchar(30) NOT NULL DEFAULT 'BAO_GIA',
    `status` varchar(20) NOT NULL DEFAULT 'NEW',
    `internal_note` varchar(1000) DEFAULT NULL,
    `contacted_at` datetime(3) DEFAULT NULL,
    `contacted_by_admin_id` bigint DEFAULT NULL,
    `source_page` varchar(200) DEFAULT NULL,
    `ip_address` varchar(64) DEFAULT NULL,
    `user_agent` varchar(300) DEFAULT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `fk_leads_contacted_by` FOREIGN KEY (`contacted_by_admin_id`) REFERENCES `admin_users` (`id`),
    CONSTRAINT `chk_leads_name` CHECK ((length(trim(`full_name`)) > 0)),
    CONSTRAINT `chk_leads_phone` CHECK ((length(trim(`phone`)) > 0)),
    CONSTRAINT `chk_leads_request_type` CHECK ((`request_type` in ('BAO_GIA','TU_VAN_KY_THUAT','DAT_HANG','KHAC'))),
    CONSTRAINT `chk_leads_status` CHECK ((`status` in ('NEW','CONTACTED','CLOSED')))
);

CREATE TABLE `customer_payment_reminders` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `customer_id` bigint NOT NULL,
    `document_id` bigint DEFAULT NULL,
    `remind_on` date NOT NULL,
    `note` varchar(500) DEFAULT NULL,
    `is_done` tinyint(1) NOT NULL DEFAULT '0',
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `fk_reminders_customer` FOREIGN KEY (`customer_id`) REFERENCES `customers` (`id`),
    CONSTRAINT `fk_reminders_document` FOREIGN KEY (`document_id`) REFERENCES `stock_documents` (`id`)
);

CREATE TABLE `customers` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `shop_id` bigint NOT NULL,
    `name` varchar(200) NOT NULL,
    `phone` varchar(30) DEFAULT NULL,
    `note` varchar(500) DEFAULT NULL,
    `is_active` tinyint(1) NOT NULL DEFAULT '1',
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `uq_customers_shop_name` UNIQUE (`shop_id`,`name`),
    CONSTRAINT `fk_customers_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`)
);

CREATE TABLE `distribution_inventory_count_evidence` (
    `shop_id` bigint NOT NULL,
    `product_id` bigint NOT NULL,
    `category_id` bigint NOT NULL,
    `counted_quantity_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`counted_quantity_kg`, 19, 6)),
    `counted_at` datetime(3) NOT NULL,
    `scrap_quantity_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL DEFAULT '0.000000' CHECK (decimal_fits(`scrap_quantity_kg`, 19, 6)),
    `loss_quantity_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL DEFAULT '0.000000' CHECK (decimal_fits(`loss_quantity_kg`, 19, 6)),
    PRIMARY KEY (`shop_id`,`product_id`,`category_id`),
    CONSTRAINT `fk_dist_count_category` FOREIGN KEY (`category_id`) REFERENCES `product_categories` (`id`),
    CONSTRAINT `fk_dist_count_product` FOREIGN KEY (`product_id`) REFERENCES `products` (`id`),
    CONSTRAINT `fk_dist_count_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`),
    CONSTRAINT `chk_dist_count_nonnegative` CHECK ((decimal_compare(`counted_quantity_kg`, '0') >= 0)),
    CONSTRAINT `chk_dist_loss_nonnegative` CHECK ((decimal_compare(`loss_quantity_kg`, '0') >= 0)),
    CONSTRAINT `chk_dist_scrap_nonnegative` CHECK ((decimal_compare(`scrap_quantity_kg`, '0') >= 0))
);

CREATE TABLE `distribution_period_closings` (
    `shop_id` bigint NOT NULL,
    `period_from` date NOT NULL,
    `period_to` date NOT NULL,
    `quantity_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`quantity_kg`, 19, 6)),
    `inventory_value` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`inventory_value`, 19, 4)),
    `profit` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`profit`, 19, 4)),
    PRIMARY KEY (`shop_id`,`period_from`,`period_to`),
    CONSTRAINT `distribution_period_closings_ibfk_1` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`)
);

CREATE TABLE `document_sequences` (
    `document_type` varchar(30) NOT NULL,
    `period_key` char(6) NOT NULL,
    `last_number` int NOT NULL,
    PRIMARY KEY (`document_type`,`period_key`),
    CONSTRAINT `chk_sequence_value` CHECK ((`last_number` >= 0))
);

CREATE TABLE `employee_pay_rates` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `employee_id` bigint NOT NULL,
    `effective_from` date NOT NULL,
    `effective_to` date DEFAULT NULL,
    `daily_rate` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`daily_rate`, 19, 4)),
    `standard_hours_per_day` DECIMAL_TEXT(8,2) COLLATE decimal_text NOT NULL DEFAULT '8.00' CHECK (decimal_fits(`standard_hours_per_day`, 8, 2)),
    `overtime_weekday_rate` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`overtime_weekday_rate`, 19, 4)),
    `overtime_restday_rate` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`overtime_restday_rate`, 19, 4)),
    `overtime_holiday_rate` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`overtime_holiday_rate`, 19, 4)),
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `overtime_session_rate` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`overtime_session_rate`, 19, 4)),
    CONSTRAINT `fk_pay_rate_employee` FOREIGN KEY (`employee_id`) REFERENCES `employees` (`id`),
    CONSTRAINT `chk_overtime_session_rate` CHECK ((decimal_compare(`overtime_session_rate`, '0') >= 0)),
    CONSTRAINT `chk_pay_rate_amounts` CHECK (((decimal_compare(`daily_rate`, '0') >= 0) and (decimal_compare(`standard_hours_per_day`, '0') > 0) and (decimal_compare(`overtime_weekday_rate`, '0') >= 0) and (decimal_compare(`overtime_restday_rate`, '0') >= 0) and (decimal_compare(`overtime_holiday_rate`, '0') >= 0))),
    CONSTRAINT `chk_pay_rate_dates` CHECK (((`effective_to` is null) or (`effective_to` >= `effective_from`)))
);

CREATE TABLE `employees` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `employee_code` varchar(50) NOT NULL,
    `full_name` varchar(150) NOT NULL,
    `phone` varchar(30) DEFAULT NULL,
    `address` varchar(300) DEFAULT NULL,
    `hire_date` date DEFAULT NULL,
    `termination_date` date DEFAULT NULL,
    `is_active` tinyint(1) NOT NULL DEFAULT '1',
    `notes` text,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `shop_id` bigint NOT NULL DEFAULT '1',
    CONSTRAINT `uq_employee_code` UNIQUE (`employee_code`),
    CONSTRAINT `fk_employees_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`),
    CONSTRAINT `chk_employee_name` CHECK ((length(trim(`full_name`)) > 0))
);

CREATE TABLE `factory_raw_count_layers` (
    `year_number` int NOT NULL,
    `category_id` bigint NOT NULL,
    `purchase_item_id` bigint NOT NULL,
    `quantity_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`quantity_kg`, 19, 6)),
    `unit_cost_per_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`unit_cost_per_kg`, 19, 6)),
    `value_amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`value_amount`, 19, 4)),
    PRIMARY KEY (`year_number`,`category_id`,`purchase_item_id`),
    CONSTRAINT `fk_factory_layer_count` FOREIGN KEY (`year_number`, `category_id`) REFERENCES `factory_raw_counts` (`year_number`, `category_id`) ON DELETE CASCADE,
    CONSTRAINT `fk_factory_layer_item` FOREIGN KEY (`purchase_item_id`) REFERENCES `stock_document_items` (`id`)
);

CREATE TABLE `factory_raw_counts` (
    `year_number` int NOT NULL,
    `category_id` bigint NOT NULL,
    `quantity_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`quantity_kg`, 19, 6)),
    `value_amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`value_amount`, 19, 4)),
    PRIMARY KEY (`year_number`,`category_id`),
    CONSTRAINT `fk_factory_raw_category` FOREIGN KEY (`category_id`) REFERENCES `product_categories` (`id`),
    CONSTRAINT `chk_factory_raw_quantity` CHECK (((decimal_compare(`quantity_kg`, '0') >= 0) and (decimal_compare(`value_amount`, '0') >= 0)))
);

CREATE TABLE `factory_scrap_payments` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `scrap_sale_id` bigint NOT NULL,
    `payment_date` datetime(3) NOT NULL,
    `amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`amount`, 19, 4)),
    `payment_method` varchar(30) NOT NULL,
    `collected_by` varchar(80) NOT NULL,
    `financial_transaction_id` bigint NOT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `idempotency_key` varchar(80) DEFAULT NULL,
    CONSTRAINT `uq_factory_scrap_payment_finance` UNIQUE (`financial_transaction_id`),
    CONSTRAINT `uq_factory_scrap_payment_key` UNIQUE (`idempotency_key`),
    CONSTRAINT `fk_factory_scrap_payment_finance` FOREIGN KEY (`financial_transaction_id`) REFERENCES `financial_transactions` (`id`),
    CONSTRAINT `fk_factory_scrap_payment_sale` FOREIGN KEY (`scrap_sale_id`) REFERENCES `factory_scrap_sales` (`id`),
    CONSTRAINT `chk_factory_scrap_payment_amount` CHECK ((decimal_compare(`amount`, '0') > 0))
);

CREATE TABLE `factory_scrap_sales` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `shop_id` bigint NOT NULL,
    `sale_date` datetime(3) NOT NULL,
    `buyer_name` varchar(200) NOT NULL,
    `seller_name` varchar(150) NOT NULL,
    `quantity_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`quantity_kg`, 19, 6)),
    `unit_price` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`unit_price`, 19, 4)),
    `total_amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`total_amount`, 19, 4)),
    `notes` varchar(500) DEFAULT NULL,
    `status` varchar(20) NOT NULL DEFAULT 'CONFIRMED',
    `void_reason` varchar(500) DEFAULT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `idempotency_key` varchar(80) DEFAULT NULL,
    CONSTRAINT `uq_factory_scrap_sale_key` UNIQUE (`idempotency_key`),
    CONSTRAINT `fk_factory_scrap_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`),
    CONSTRAINT `chk_factory_scrap_price` CHECK (((decimal_compare(`unit_price`, '0') >= 0) and (decimal_compare(`total_amount`, '0') >= 0))),
    CONSTRAINT `chk_factory_scrap_qty` CHECK ((decimal_compare(`quantity_kg`, '0') > 0)),
    CONSTRAINT `chk_factory_scrap_status` CHECK ((`status` in ('CONFIRMED','VOID')))
);

CREATE TABLE `factory_year_counts` (
    `year_number` int NOT NULL,
    `opening_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL DEFAULT '0.000000' CHECK (decimal_fits(`opening_kg`, 19, 6)),
    `opening_value` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`opening_value`, 19, 4)),
    `raw_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL DEFAULT '0.000000' CHECK (decimal_fits(`raw_kg`, 19, 6)),
    `raw_value` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`raw_value`, 19, 4)),
    `scrap_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL DEFAULT '0.000000' CHECK (decimal_fits(`scrap_kg`, 19, 6)),
    `scrap_value` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`scrap_value`, 19, 4)),
    `work_in_progress_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL DEFAULT '0.000000' CHECK (decimal_fits(`work_in_progress_kg`, 19, 6)),
    `work_in_progress_value` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`work_in_progress_value`, 19, 4)),
    `finished_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL DEFAULT '0.000000' CHECK (decimal_fits(`finished_kg`, 19, 6)),
    `finished_value` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`finished_value`, 19, 4)),
    `status` varchar(20) NOT NULL DEFAULT 'DRAFT',
    `notes` varchar(500) DEFAULT NULL,
    `closed_at` datetime(3) DEFAULT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `closed_payroll_cost` DECIMAL_TEXT(19,4) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`closed_payroll_cost`, 19, 4)),
    `period_from` date NOT NULL,
    `period_to` date NOT NULL,
    PRIMARY KEY (`year_number`),
    CONSTRAINT `chk_factory_count_kg` CHECK (((decimal_compare(`opening_kg`, '0') >= 0) and (decimal_compare(`raw_kg`, '0') >= 0) and (decimal_compare(`scrap_kg`, '0') >= 0) and (decimal_compare(`work_in_progress_kg`, '0') >= 0) and (decimal_compare(`finished_kg`, '0') >= 0))),
    CONSTRAINT `chk_factory_count_status` CHECK ((`status` in ('DRAFT','CLOSED'))),
    CONSTRAINT `chk_factory_count_value` CHECK (((decimal_compare(`opening_value`, '0') >= 0) and (decimal_compare(`raw_value`, '0') >= 0) and (decimal_compare(`scrap_value`, '0') >= 0) and (decimal_compare(`work_in_progress_value`, '0') >= 0) and (decimal_compare(`finished_value`, '0') >= 0)))
);

CREATE TABLE `financial_transactions` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `transaction_code` varchar(50) NOT NULL,
    `transaction_date` datetime(3) NOT NULL,
    `transaction_type` varchar(10) NOT NULL,
    `category` varchar(30) NOT NULL,
    `amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`amount`, 19, 4)),
    `description` varchar(500) DEFAULT NULL,
    `reference_type` varchar(30) DEFAULT NULL,
    `reference_id` bigint DEFAULT NULL,
    `status` varchar(20) NOT NULL DEFAULT 'CONFIRMED',
    `idempotency_key` varchar(80) DEFAULT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `shop_id` bigint NOT NULL DEFAULT '1',
    `is_internal` tinyint(1) NOT NULL DEFAULT '0',
    `spent_by` varchar(150) DEFAULT NULL,
    `monthly_summary` tinyint(1) NOT NULL DEFAULT '0',
    CONSTRAINT `uq_finance_code` UNIQUE (`transaction_code`),
    CONSTRAINT `uq_finance_idempotency` UNIQUE (`idempotency_key`),
    CONSTRAINT `fk_finance_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`),
    CONSTRAINT `chk_finance_amount` CHECK ((decimal_compare(`amount`, '0') > 0)),
    CONSTRAINT `chk_finance_category_type` CHECK ((((`transaction_type` = 'INCOME') and (`category` in ('SALE_RECEIPT','OTHER_INCOME'))) or ((`transaction_type` = 'EXPENSE') and (`category` in ('PURCHASE_PAYMENT','OPERATING_EXPENSE','MAINTENANCE','PAYROLL','OTHER_EXPENSE'))))),
    CONSTRAINT `chk_finance_status` CHECK ((`status` in ('CONFIRMED','VOID'))),
    CONSTRAINT `chk_finance_type` CHECK ((`transaction_type` in ('INCOME','EXPENSE')))
);

CREATE TABLE `holiday_employee_bonuses` (
    `holiday_id` bigint NOT NULL,
    `employee_id` bigint NOT NULL,
    `received` tinyint(1) NOT NULL DEFAULT '0',
    PRIMARY KEY (`holiday_id`,`employee_id`),
    CONSTRAINT `holiday_employee_bonuses_ibfk_1` FOREIGN KEY (`holiday_id`) REFERENCES `holidays` (`id`),
    CONSTRAINT `holiday_employee_bonuses_ibfk_2` FOREIGN KEY (`employee_id`) REFERENCES `employees` (`id`)
);

CREATE TABLE `holidays` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `holiday_date` date NOT NULL,
    `name` varchar(150) NOT NULL,
    `holiday_type` varchar(30) NOT NULL DEFAULT 'PUBLIC_HOLIDAY',
    `is_paid` tinyint(1) NOT NULL DEFAULT '1',
    `day_pay` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`day_pay`, 19, 4)),
    `notes` varchar(500) DEFAULT NULL,
    `bonus_amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`bonus_amount`, 19, 4)),
    CONSTRAINT `uq_holiday_date_name` UNIQUE (`holiday_date`,`name`),
    CONSTRAINT `chk_holiday_day_pay` CHECK ((decimal_compare(`day_pay`, '0') >= 0)),
    CONSTRAINT `chk_holiday_type` CHECK ((`holiday_type` in ('SHOP_CLOSED','NATIONAL_HOLIDAY','CATHOLIC_HOLIDAY')))
);

CREATE TABLE `monthly_books` (
    `shop_id` bigint NOT NULL,
    `month_start` date NOT NULL,
    `period_year` smallint NOT NULL,
    `snapshot_json` longtext NOT NULL,
    `closed_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    PRIMARY KEY (`shop_id`,`month_start`),
    CONSTRAINT `fk_monthly_books_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`)
);

CREATE TABLE `overtime_records` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `attendance_id` bigint NOT NULL,
    `overtime_type` varchar(20) NOT NULL,
    `start_at` datetime(3) DEFAULT NULL,
    `end_at` datetime(3) DEFAULT NULL,
    `overtime_hours` DECIMAL_TEXT(8,3) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`overtime_hours`, 8, 3)),
    `hourly_rate_snapshot` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`hourly_rate_snapshot`, 19, 4)),
    `amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`amount`, 19, 4)),
    `is_approved` tinyint(1) NOT NULL DEFAULT '0',
    `notes` varchar(500) DEFAULT NULL,
    `pay_unit` varchar(10) NOT NULL DEFAULT 'HOUR',
    CONSTRAINT `fk_overtime_attendance` FOREIGN KEY (`attendance_id`) REFERENCES `attendance_records` (`id`),
    CONSTRAINT `chk_overtime_amount` CHECK (((decimal_compare(`overtime_hours`, '0') >= 0) and (decimal_compare(`hourly_rate_snapshot`, '0') >= 0) and (decimal_compare(`amount`, '0') >= 0))),
    CONSTRAINT `chk_overtime_pay_unit` CHECK ((`pay_unit` in ('HOUR','SESSION'))),
    CONSTRAINT `chk_overtime_type` CHECK ((`overtime_type` in ('WEEKDAY','RESTDAY','HOLIDAY')))
);

CREATE TABLE `payroll_advance_entries` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `payroll_detail_id` bigint NOT NULL,
    `advance_date` date NOT NULL,
    `amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`amount`, 19, 4)),
    `note` varchar(500) DEFAULT NULL,
    `idempotency_key` varchar(80) NOT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `uq_payroll_advance_key` UNIQUE (`idempotency_key`),
    CONSTRAINT `fk_payroll_advance_detail` FOREIGN KEY (`payroll_detail_id`) REFERENCES `payroll_details` (`id`),
    CONSTRAINT `chk_payroll_advance_amount` CHECK ((decimal_compare(`amount`, '0') > 0))
);

CREATE TABLE `payroll_details` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `payroll_period_id` bigint NOT NULL,
    `employee_id` bigint NOT NULL,
    `credited_days` DECIMAL_TEXT(8,3) COLLATE decimal_text NOT NULL DEFAULT '0.000' CHECK (decimal_fits(`credited_days`, 8, 3)),
    `base_pay` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`base_pay`, 19, 4)),
    `overtime_pay` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`overtime_pay`, 19, 4)),
    `bonus_pay` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`bonus_pay`, 19, 4)),
    `allowances` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`allowances`, 19, 4)),
    `deductions` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`deductions`, 19, 4)),
    `total_pay` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`total_pay`, 19, 4)),
    `calculation_snapshot` json DEFAULT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `holiday_bonus_pay` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`holiday_bonus_pay`, 19, 4)),
    `advance_amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`advance_amount`, 19, 4)),
    `overtime_hours` DECIMAL_TEXT(12,3) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`overtime_hours`, 12, 3)),
    `holiday_bonus_received` DECIMAL_TEXT(19,4) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`holiday_bonus_received`, 19, 4)),
    CONSTRAINT `uq_payroll_employee` UNIQUE (`payroll_period_id`,`employee_id`),
    CONSTRAINT `fk_payroll_detail_employee` FOREIGN KEY (`employee_id`) REFERENCES `employees` (`id`),
    CONSTRAINT `fk_payroll_detail_period` FOREIGN KEY (`payroll_period_id`) REFERENCES `payroll_periods` (`id`),
    CONSTRAINT `chk_payroll_bonus` CHECK ((decimal_compare(`bonus_pay`, '0') >= 0)),
    CONSTRAINT `chk_payroll_components` CHECK (((decimal_compare(`credited_days`, '0') >= 0) and (decimal_compare(`base_pay`, '0') >= 0) and (decimal_compare(`overtime_pay`, '0') >= 0) and (decimal_compare(`allowances`, '0') >= 0) and (decimal_compare(`deductions`, '0') >= 0))),
    CONSTRAINT `chk_payroll_total` CHECK (decimal_compare(total_pay, decimal_max(decimal_subtract(decimal_subtract(decimal_add(decimal_add(decimal_add(base_pay, overtime_pay), bonus_pay), allowances), deductions), advance_amount), '0')) = 0)
);

CREATE TABLE `payroll_periods` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `period_year` smallint NOT NULL,
    `period_month` tinyint NOT NULL,
    `status` varchar(20) NOT NULL DEFAULT 'OPEN',
    `closed_at` datetime(3) DEFAULT NULL,
    `closed_by_admin_id` bigint DEFAULT NULL,
    `reopened_at` datetime(3) DEFAULT NULL,
    `reopened_by_admin_id` bigint DEFAULT NULL,
    `reopen_reason` varchar(500) DEFAULT NULL,
    `notes` varchar(500) DEFAULT NULL,
    CONSTRAINT `uq_payroll_period` UNIQUE (`period_year`,`period_month`),
    CONSTRAINT `fk_payroll_closed_by` FOREIGN KEY (`closed_by_admin_id`) REFERENCES `admin_users` (`id`),
    CONSTRAINT `fk_payroll_reopened_by` FOREIGN KEY (`reopened_by_admin_id`) REFERENCES `admin_users` (`id`),
    CONSTRAINT `chk_payroll_month` CHECK ((`period_month` between 1 and 12)),
    CONSTRAINT `chk_payroll_status` CHECK ((`status` in ('OPEN','CLOSED')))
);

CREATE TABLE `product_categories` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `name` varchar(100) NOT NULL,
    `description` varchar(500) DEFAULT NULL,
    `reference_purchase_price` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`reference_purchase_price`, 19, 4)),
    `default_selling_price` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`default_selling_price`, 19, 4)),
    `default_selling_price_ta` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`default_selling_price_ta`, 19, 4)),
    `default_selling_price_ton` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`default_selling_price_ton`, 19, 4)),
    `default_selling_price_m2` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`default_selling_price_m2`, 19, 4)),
    `is_active` tinyint(1) NOT NULL DEFAULT '1',
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `shop_id` bigint NOT NULL DEFAULT '1',
    CONSTRAINT `uq_category_shop_name` UNIQUE (`shop_id`,`name`),
    CONSTRAINT `fk_categories_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`),
    CONSTRAINT `chk_category_name` CHECK ((length(trim(`name`)) > 0)),
    CONSTRAINT `chk_category_prices` CHECK (((decimal_compare(`reference_purchase_price`, '0') >= 0) and (decimal_compare(`default_selling_price`, '0') >= 0) and (decimal_compare(`default_selling_price_ta`, '0') >= 0) and (decimal_compare(`default_selling_price_ton`, '0') >= 0) and (decimal_compare(`default_selling_price_m2`, '0') >= 0)))
);

CREATE TABLE `product_purchase_prices` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `product_id` bigint NOT NULL,
    `effective_from` date NOT NULL,
    `effective_to` date DEFAULT NULL,
    `price_per_base` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`price_per_base`, 19, 6)),
    `note` varchar(500) DEFAULT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `fk_purchase_price_product` FOREIGN KEY (`product_id`) REFERENCES `products` (`id`),
    CONSTRAINT `chk_purchase_price_amount` CHECK ((decimal_compare(`price_per_base`, '0') >= 0)),
    CONSTRAINT `chk_purchase_price_dates` CHECK (((`effective_to` is null) or (`effective_to` >= `effective_from`)))
);

CREATE TABLE `product_units` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `product_id` bigint NOT NULL,
    `unit_name` varchar(30) NOT NULL,
    `factor_to_base` DECIMAL_TEXT(19,8) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`factor_to_base`, 19, 8)),
    `is_base_unit` tinyint(1) NOT NULL DEFAULT '0',
    `is_default_selling_unit` tinyint(1) NOT NULL DEFAULT '0',
    `is_active` tinyint(1) NOT NULL DEFAULT '1',
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `base_unit_guard` bigint GENERATED ALWAYS AS ((case when (`is_base_unit` = 1) then `product_id` else NULL end)) STORED,
    `default_selling_guard` bigint GENERATED ALWAYS AS ((case when (`is_default_selling_unit` = 1) then `product_id` else NULL end)) STORED,
    CONSTRAINT `uq_product_unit` UNIQUE (`product_id`,`unit_name`),
    CONSTRAINT `uq_product_one_base_unit` UNIQUE (`base_unit_guard`),
    CONSTRAINT `uq_product_one_default_selling_unit` UNIQUE (`default_selling_guard`),
    CONSTRAINT `fk_product_units_product` FOREIGN KEY (`product_id`) REFERENCES `products` (`id`),
    CONSTRAINT `chk_base_unit_factor` CHECK (((`is_base_unit` = 0) or (decimal_compare(`factor_to_base`, '1') = 0))),
    CONSTRAINT `chk_unit_factor` CHECK ((decimal_compare(`factor_to_base`, '0') > 0)),
    CONSTRAINT `chk_unit_name` CHECK ((length(trim(`unit_name`)) > 0))
);

CREATE TABLE `products` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `product_code` varchar(50) NOT NULL,
    `name` varchar(200) NOT NULL,
    `category_id` bigint DEFAULT NULL,
    `specification` varchar(200) DEFAULT NULL,
    `base_unit_name` varchar(30) NOT NULL,
    `sell_mode` varchar(20) NOT NULL DEFAULT 'WEIGHT',
    `reference_purchase_price` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`reference_purchase_price`, 19, 4)),
    `default_selling_price` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`default_selling_price`, 19, 4)),
    `default_selling_price_ta` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`default_selling_price_ta`, 19, 4)),
    `default_selling_price_m2` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`default_selling_price_m2`, 19, 4)),
    `kg_per_m2` DECIMAL_TEXT(19,8) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`kg_per_m2`, 19, 8)),
    `image_path` mediumtext,
    `description` text,
    `is_active` tinyint(1) NOT NULL DEFAULT '1',
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `shop_id` bigint NOT NULL DEFAULT '1',
    CONSTRAINT `uq_product_shop_code` UNIQUE (`shop_id`,`product_code`),
    CONSTRAINT `fk_products_category` FOREIGN KEY (`category_id`) REFERENCES `product_categories` (`id`),
    CONSTRAINT `fk_products_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`),
    CONSTRAINT `chk_product_kg_per_m2` CHECK (((`kg_per_m2` is null) or (decimal_compare(`kg_per_m2`, '0') > 0))),
    CONSTRAINT `chk_product_names` CHECK (((length(trim(`product_code`)) > 0) and (length(trim(`name`)) > 0) and (length(trim(`base_unit_name`)) > 0))),
    CONSTRAINT `chk_product_price_m2` CHECK ((decimal_compare(`default_selling_price_m2`, '0') >= 0)),
    CONSTRAINT `chk_product_prices` CHECK (((decimal_compare(`reference_purchase_price`, '0') >= 0) and (decimal_compare(`default_selling_price`, '0') >= 0) and (decimal_compare(`default_selling_price_ta`, '0') >= 0))),
    CONSTRAINT `chk_product_sell_mode` CHECK ((`sell_mode` in ('WEIGHT','AREA')))
);

CREATE TABLE `revoked_login_sessions` (
    `token_id` char(36) NOT NULL,
    PRIMARY KEY (`token_id`)
);

CREATE TABLE `sales_payments` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `document_id` bigint NOT NULL,
    `payment_date` datetime(3) NOT NULL,
    `amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`amount`, 19, 4)),
    `payment_method` varchar(30) NOT NULL,
    `note` varchar(500) DEFAULT NULL,
    `collected_by_name` varchar(80) DEFAULT NULL,
    `financial_transaction_id` bigint DEFAULT NULL,
    `idempotency_key` varchar(80) DEFAULT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `uq_payment_finance` UNIQUE (`financial_transaction_id`),
    CONSTRAINT `uq_payment_idempotency` UNIQUE (`idempotency_key`),
    CONSTRAINT `fk_payment_document` FOREIGN KEY (`document_id`) REFERENCES `stock_documents` (`id`),
    CONSTRAINT `fk_payment_finance` FOREIGN KEY (`financial_transaction_id`) REFERENCES `financial_transactions` (`id`),
    CONSTRAINT `chk_payment_amount` CHECK ((decimal_compare(`amount`, '0') > 0))
);

CREATE TABLE `shop_month_periods` (
    `shop_id` bigint NOT NULL,
    `month_start` date NOT NULL,
    `period_year` smallint NOT NULL,
    `closed_at` datetime(3) DEFAULT NULL,
    `opened_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    PRIMARY KEY (`shop_id`,`month_start`),
    CONSTRAINT `fk_shop_month_closures_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`)
);

CREATE TABLE `shops` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `code` varchar(30) NOT NULL,
    `name` varchar(150) NOT NULL,
    `has_payroll` tinyint(1) NOT NULL DEFAULT '0',
    CONSTRAINT `uq_shop_code` UNIQUE (`code`)
);

CREATE TABLE `stock_balances` (
    `product_id` bigint NOT NULL,
    `category_id` bigint NOT NULL,
    `quantity_base` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL DEFAULT '0.000000' CHECK (decimal_fits(`quantity_base`, 19, 6)),
    `average_cost_per_base` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL DEFAULT '0.000000' CHECK (decimal_fits(`average_cost_per_base`, 19, 6)),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    PRIMARY KEY (`product_id`,`category_id`),
    CONSTRAINT `fk_stock_balances_v13_category` FOREIGN KEY (`category_id`) REFERENCES `product_categories` (`id`),
    CONSTRAINT `fk_stock_balances_v13_product` FOREIGN KEY (`product_id`) REFERENCES `products` (`id`),
    CONSTRAINT `chk_stock_v13_cost` CHECK ((decimal_compare(`average_cost_per_base`, '0') >= 0)),
    CONSTRAINT `chk_stock_v13_quantity` CHECK ((decimal_compare(`quantity_base`, '0') >= 0))
);

CREATE TABLE `stock_document_items` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `document_id` bigint NOT NULL,
    `product_id` bigint NOT NULL,
    `category_id` bigint NOT NULL,
    `unit_id` bigint DEFAULT NULL,
    `product_code_snapshot` varchar(50) NOT NULL,
    `product_name_snapshot` varchar(200) NOT NULL,
    `category_name_snapshot` varchar(100) NOT NULL,
    `unit_name_snapshot` varchar(30) NOT NULL,
    `billing_unit` varchar(10) DEFAULT NULL,
    `width_m` DECIMAL_TEXT(19,6) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`width_m`, 19, 6)),
    `height_m` DECIMAL_TEXT(19,6) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`height_m`, 19, 6)),
    `quantity_document` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`quantity_document`, 19, 6)),
    `factor_to_base_snapshot` DECIMAL_TEXT(19,8) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`factor_to_base_snapshot`, 19, 8)),
    `quantity_base` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`quantity_base`, 19, 6)),
    `unit_price` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`unit_price`, 19, 4)),
    `line_discount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`line_discount`, 19, 4)),
    `line_total` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`line_total`, 19, 4)),
    `cost_per_base_snapshot` DECIMAL_TEXT(19,6) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`cost_per_base_snapshot`, 19, 6)),
    `cost_total_snapshot` DECIMAL_TEXT(19,4) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`cost_total_snapshot`, 19, 4)),
    `purchase_price_id` bigint DEFAULT NULL,
    `standard_cost_per_base_snapshot` DECIMAL_TEXT(19,6) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`standard_cost_per_base_snapshot`, 19, 6)),
    `standard_cost_total_snapshot` DECIMAL_TEXT(19,4) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`standard_cost_total_snapshot`, 19, 4)),
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `factory_purchase_item_id` bigint DEFAULT NULL,
    `factory_reference_cost_per_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`factory_reference_cost_per_kg`, 19, 6)),
    `entered_cost_per_kg` DECIMAL_TEXT(18,6) COLLATE decimal_text DEFAULT NULL CHECK (decimal_fits(`entered_cost_per_kg`, 18, 6)),
    CONSTRAINT `fk_factory_sale_purchase_item` FOREIGN KEY (`factory_purchase_item_id`) REFERENCES `stock_document_items` (`id`),
    CONSTRAINT `fk_item_category_purchase_price` FOREIGN KEY (`purchase_price_id`) REFERENCES `category_purchase_prices` (`id`),
    CONSTRAINT `fk_items_category` FOREIGN KEY (`category_id`) REFERENCES `product_categories` (`id`),
    CONSTRAINT `fk_items_document` FOREIGN KEY (`document_id`) REFERENCES `stock_documents` (`id`),
    CONSTRAINT `fk_items_product` FOREIGN KEY (`product_id`) REFERENCES `products` (`id`),
    CONSTRAINT `fk_items_unit` FOREIGN KEY (`unit_id`) REFERENCES `product_units` (`id`),
    CONSTRAINT `chk_item_billing_unit` CHECK (((`billing_unit` is null) or (`billing_unit` in ('kg','m2')))),
    CONSTRAINT `chk_item_dimensions` CHECK ((((`width_m` is null) and (`height_m` is null)) or ((`width_m` is not null) and (`height_m` is not null) and (decimal_compare(`width_m`, '0') > 0) and (decimal_compare(`height_m`, '0') > 0)))),
    CONSTRAINT `chk_item_price` CHECK (((decimal_compare(`unit_price`, '0') >= 0) and (decimal_compare(`line_discount`, '0') >= 0) and (decimal_compare(`line_total`, '0') >= 0))),
    CONSTRAINT `chk_item_quantity` CHECK (((decimal_compare(`quantity_document`, '0') > 0) and (decimal_compare(`quantity_base`, '0') > 0) and (decimal_compare(`factor_to_base_snapshot`, '0') > 0)))
);

CREATE TABLE `stock_documents` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `document_code` varchar(50) NOT NULL,
    `document_type` varchar(30) NOT NULL,
    `status` varchar(20) NOT NULL DEFAULT 'DRAFT',
    `document_date` datetime(3) NOT NULL,
    `counterparty_name` varchar(200) DEFAULT NULL,
    `customer_id` bigint DEFAULT NULL,
    `issued_by` varchar(150) DEFAULT NULL,
    `received_by` varchar(150) DEFAULT NULL,
    `reason` varchar(500) DEFAULT NULL,
    `subtotal` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`subtotal`, 19, 4)),
    `discount_amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`discount_amount`, 19, 4)),
    `total_amount` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0.0000' CHECK (decimal_fits(`total_amount`, 19, 4)),
    `payment_status` varchar(20) NOT NULL DEFAULT 'UNPAID',
    `payment_method` varchar(30) DEFAULT NULL,
    `version` int NOT NULL DEFAULT '0',
    `reversal_of_document_id` bigint DEFAULT NULL,
    `idempotency_key` varchar(80) DEFAULT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `confirmed_at` datetime(3) DEFAULT NULL,
    `cancelled_at` datetime(3) DEFAULT NULL,
    `trashed_at` datetime(3) DEFAULT NULL,
    `notes` text,
    `shop_id` bigint NOT NULL DEFAULT '1',
    `is_internal` tinyint(1) NOT NULL DEFAULT '0',
    `internal_pair_document_id` bigint DEFAULT NULL,
    `paper_source` tinyint(1) NOT NULL DEFAULT '0',
    CONSTRAINT `uq_document_code` UNIQUE (`document_code`),
    CONSTRAINT `uq_document_idempotency` UNIQUE (`idempotency_key`),
    CONSTRAINT `uq_document_reversal_once` UNIQUE (`reversal_of_document_id`),
    CONSTRAINT `uq_document_internal_pair` UNIQUE (`internal_pair_document_id`),
    CONSTRAINT `fk_document_internal_pair` FOREIGN KEY (`internal_pair_document_id`) REFERENCES `stock_documents` (`id`),
    CONSTRAINT `fk_document_reversal` FOREIGN KEY (`reversal_of_document_id`) REFERENCES `stock_documents` (`id`),
    CONSTRAINT `fk_documents_customer` FOREIGN KEY (`customer_id`) REFERENCES `customers` (`id`),
    CONSTRAINT `fk_documents_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`),
    CONSTRAINT `chk_document_amounts` CHECK (((decimal_compare(`subtotal`, '0') >= 0) and (decimal_compare(`discount_amount`, '0') >= 0) and (decimal_compare(`total_amount`, '0') >= 0))),
    CONSTRAINT `chk_document_status` CHECK ((`status` in ('DRAFT','CONFIRMED','CANCELLED'))),
    CONSTRAINT `chk_document_type` CHECK ((`document_type` in ('PURCHASE','SALE','ADJUSTMENT_IN','ADJUSTMENT_OUT'))),
    CONSTRAINT `chk_payment_status` CHECK ((`payment_status` in ('UNPAID','PARTIAL','PAID')))
);

CREATE TABLE `stock_movements` (
    `id` INTEGER PRIMARY KEY AUTOINCREMENT,
    `document_id` bigint NOT NULL,
    `document_item_id` bigint NOT NULL,
    `product_id` bigint NOT NULL,
    `category_id` bigint NOT NULL,
    `movement_type` varchar(20) NOT NULL,
    `quantity_delta_base` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`quantity_delta_base`, 19, 6)),
    `unit_cost` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL DEFAULT '0.000000' CHECK (decimal_fits(`unit_cost`, 19, 6)),
    `movement_at` datetime(3) NOT NULL,
    `created_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    CONSTRAINT `uq_movement_item` UNIQUE (`document_item_id`),
    CONSTRAINT `fk_movement_category` FOREIGN KEY (`category_id`) REFERENCES `product_categories` (`id`),
    CONSTRAINT `fk_movement_document` FOREIGN KEY (`document_id`) REFERENCES `stock_documents` (`id`),
    CONSTRAINT `fk_movement_item` FOREIGN KEY (`document_item_id`) REFERENCES `stock_document_items` (`id`),
    CONSTRAINT `fk_movement_product` FOREIGN KEY (`product_id`) REFERENCES `products` (`id`),
    CONSTRAINT `chk_movement_delta` CHECK ((decimal_compare(`quantity_delta_base`, '0') <> 0)),
    CONSTRAINT `chk_movement_type` CHECK ((`movement_type` in ('IN','OUT')))
);

CREATE TABLE `year_end_balances` (
    `shop_id` bigint NOT NULL,
    `year_number` int NOT NULL,
    `inventory_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`inventory_kg`, 19, 6)),
    `inventory_value` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`inventory_value`, 19, 4)),
    `customer_debt` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`customer_debt`, 19, 4)),
    `supplier_debt` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`supplier_debt`, 19, 4)),
    `profit` DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`profit`, 19, 4)),
    `closed_at` datetime(3) NOT NULL,
    `period_from` date NOT NULL,
    `period_to` date NOT NULL,
    PRIMARY KEY (`shop_id`,`year_number`),
    CONSTRAINT `year_end_balances_ibfk_1` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`)
);

CREATE TABLE `year_end_inventory_categories` (
    `shop_id` bigint NOT NULL,
    `year_number` int NOT NULL,
    `category_id` bigint NOT NULL,
    `category_name` varchar(200) NOT NULL,
    `raw_kg` DECIMAL_TEXT(19,6) COLLATE decimal_text NOT NULL CHECK (decimal_fits(`raw_kg`, 19, 6)),
    PRIMARY KEY (`shop_id`,`year_number`,`category_id`),
    CONSTRAINT `fk_year_inventory_balance` FOREIGN KEY (`shop_id`, `year_number`) REFERENCES `year_end_balances` (`shop_id`, `year_number`),
    CONSTRAINT `fk_year_inventory_category` FOREIGN KEY (`category_id`) REFERENCES `product_categories` (`id`),
    CONSTRAINT `chk_year_inventory_kg` CHECK ((decimal_compare(`raw_kg`, '0') >= 0))
);

CREATE TABLE `year_period_drafts` (
    `shop_id` bigint NOT NULL,
    `year_number` int NOT NULL,
    `period_from` date NOT NULL,
    `period_to` date NOT NULL,
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    PRIMARY KEY (`shop_id`,`year_number`),
    CONSTRAINT `fk_year_period_drafts_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`)
);

CREATE TABLE `year_period_starts` (
    `shop_id` bigint NOT NULL,
    `year_number` int NOT NULL,
    `period_from` date NOT NULL,
    `updated_at` datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    `period_name` varchar(100) NOT NULL,
    PRIMARY KEY (`shop_id`,`year_number`),
    CONSTRAINT `fk_year_period_starts_shop` FOREIGN KEY (`shop_id`) REFERENCES `shops` (`id`)
);

CREATE INDEX `attendance_day_locks_fk_day_lock_admin` ON `attendance_day_locks` (`locked_by_admin_id`);
CREATE INDEX `attendance_policies_idx_attendance_policy_from` ON `attendance_policies` (`effective_from`);
CREATE INDEX `attendance_records_idx_attendance_date` ON `attendance_records` (`work_date`);
CREATE INDEX `attendance_records_fk_attendance_pay_rate` ON `attendance_records` (`pay_rate_id`);
CREATE INDEX `audit_logs_idx_audit_date` ON `audit_logs` (`created_at`);
CREATE INDEX `audit_logs_fk_audit_admin` ON `audit_logs` (`admin_user_id`);
CREATE INDEX `backup_logs_idx_backup_started` ON `backup_logs` (`started_at`);
CREATE INDEX `category_purchase_prices_idx_cat_purchase_price_lookup` ON `category_purchase_prices` (`category_id`,`effective_from`,`effective_to`);
CREATE INDEX `category_purchase_prices_idx_cat_purchase_price_open` ON `category_purchase_prices` (`category_id`,`effective_to`);
CREATE INDEX `category_purchase_prices_idx_cat_purchase_price_lookup_id` ON `category_purchase_prices` (`category_id`,`effective_from`,`id`);
CREATE INDEX `customer_leads_idx_leads_status_created` ON `customer_leads` (`status`,`created_at`);
CREATE INDEX `customer_leads_idx_leads_phone` ON `customer_leads` (`phone`);
CREATE INDEX `customer_leads_idx_leads_created` ON `customer_leads` (`created_at`);
CREATE INDEX `customer_leads_fk_leads_contacted_by` ON `customer_leads` (`contacted_by_admin_id`);
CREATE INDEX `customer_payment_reminders_fk_reminders_document` ON `customer_payment_reminders` (`document_id`);
CREATE INDEX `customer_payment_reminders_idx_reminders_due` ON `customer_payment_reminders` (`remind_on`,`is_done`);
CREATE INDEX `customer_payment_reminders_idx_reminders_customer` ON `customer_payment_reminders` (`customer_id`);
CREATE INDEX `customers_idx_customers_shop_phone` ON `customers` (`shop_id`,`phone`);
CREATE INDEX `distribution_inventory_count_evidence_fk_dist_count_product` ON `distribution_inventory_count_evidence` (`product_id`);
CREATE INDEX `distribution_inventory_count_evidence_fk_dist_count_category` ON `distribution_inventory_count_evidence` (`category_id`);
CREATE INDEX `employee_pay_rates_idx_pay_rate_employee_date` ON `employee_pay_rates` (`employee_id`,`effective_from`);
CREATE INDEX `employees_idx_employees_active` ON `employees` (`is_active`);
CREATE INDEX `employees_fk_employees_shop` ON `employees` (`shop_id`);
CREATE INDEX `factory_raw_count_layers_fk_factory_layer_item` ON `factory_raw_count_layers` (`purchase_item_id`);
CREATE INDEX `factory_raw_counts_fk_factory_raw_category` ON `factory_raw_counts` (`category_id`);
CREATE INDEX `factory_scrap_payments_fk_factory_scrap_payment_sale` ON `factory_scrap_payments` (`scrap_sale_id`);
CREATE INDEX `factory_scrap_payments_idx_factory_scrap_payment_date` ON `factory_scrap_payments` (`payment_date`);
CREATE INDEX `factory_scrap_sales_idx_factory_scrap_date` ON `factory_scrap_sales` (`shop_id`,`status`,`sale_date`);
CREATE INDEX `financial_transactions_idx_finance_date_type` ON `financial_transactions` (`transaction_date`,`transaction_type`);
CREATE INDEX `financial_transactions_idx_finance_reference` ON `financial_transactions` (`reference_type`,`reference_id`);
CREATE INDEX `financial_transactions_idx_finance_shop_date` ON `financial_transactions` (`shop_id`,`transaction_date`);
CREATE INDEX `holiday_employee_bonuses_employee_id` ON `holiday_employee_bonuses` (`employee_id`);
CREATE INDEX `overtime_records_idx_overtime_attendance` ON `overtime_records` (`attendance_id`);
CREATE INDEX `payroll_advance_entries_idx_payroll_advance_detail` ON `payroll_advance_entries` (`payroll_detail_id`,`advance_date`);
CREATE INDEX `payroll_details_fk_payroll_detail_employee` ON `payroll_details` (`employee_id`);
CREATE INDEX `payroll_periods_fk_payroll_closed_by` ON `payroll_periods` (`closed_by_admin_id`);
CREATE INDEX `payroll_periods_fk_payroll_reopened_by` ON `payroll_periods` (`reopened_by_admin_id`);
CREATE INDEX `product_purchase_prices_idx_purchase_price_lookup` ON `product_purchase_prices` (`product_id`,`effective_from`,`effective_to`);
CREATE INDEX `product_purchase_prices_idx_purchase_price_open` ON `product_purchase_prices` (`product_id`,`effective_to`);
CREATE INDEX `product_purchase_prices_idx_purchase_price_lookup_id` ON `product_purchase_prices` (`product_id`,`effective_from`,`id`);
CREATE INDEX `products_idx_products_category_active` ON `products` (`category_id`,`is_active`);
CREATE INDEX `products_idx_products_shop` ON `products` (`shop_id`);
CREATE INDEX `sales_payments_idx_payments_document` ON `sales_payments` (`document_id`);
CREATE INDEX `sales_payments_idx_payments_date` ON `sales_payments` (`payment_date`);
CREATE INDEX `stock_balances_fk_stock_balances_v13_category` ON `stock_balances` (`category_id`);
CREATE INDEX `stock_document_items_idx_items_document` ON `stock_document_items` (`document_id`);
CREATE INDEX `stock_document_items_idx_items_product` ON `stock_document_items` (`product_id`);
CREATE INDEX `stock_document_items_fk_items_unit` ON `stock_document_items` (`unit_id`);
CREATE INDEX `stock_document_items_idx_items_purchase_price` ON `stock_document_items` (`purchase_price_id`);
CREATE INDEX `stock_document_items_fk_items_category` ON `stock_document_items` (`category_id`);
CREATE INDEX `stock_document_items_idx_factory_sale_reference` ON `stock_document_items` (`factory_reference_cost_per_kg`,`category_id`);
CREATE INDEX `stock_document_items_fk_factory_sale_purchase_item` ON `stock_document_items` (`factory_purchase_item_id`);
CREATE INDEX `stock_documents_idx_documents_report` ON `stock_documents` (`document_type`,`status`,`document_date`);
CREATE INDEX `stock_documents_idx_documents_date` ON `stock_documents` (`document_date`);
CREATE INDEX `stock_documents_idx_documents_shop_date` ON `stock_documents` (`shop_id`,`document_date`);
CREATE INDEX `stock_documents_idx_documents_customer` ON `stock_documents` (`customer_id`);
CREATE INDEX `stock_documents_idx_documents_trashed` ON `stock_documents` (`trashed_at`);
CREATE INDEX `stock_movements_idx_movement_product_date` ON `stock_movements` (`product_id`,`movement_at`);
CREATE INDEX `stock_movements_idx_movement_document` ON `stock_movements` (`document_id`);
CREATE INDEX `stock_movements_fk_movement_category` ON `stock_movements` (`category_id`);
CREATE INDEX `stock_movements_idx_movement_product_category_date` ON `stock_movements` (`product_id`,`category_id`,`movement_at`);
CREATE INDEX `year_end_inventory_categories_fk_year_inventory_category` ON `year_end_inventory_categories` (`category_id`);

CREATE TRIGGER trg_products_base_unit AFTER INSERT ON products
BEGIN
    INSERT INTO product_units (product_id, unit_name, factor_to_base, is_base_unit, is_default_selling_unit, is_active)
    VALUES (NEW.id, NEW.base_unit_name, 1, 1, 1, 1);
END;

INSERT INTO `shops` (`id`, `code`, `name`, `has_payroll`) VALUES (1,'MANUFACTURING','Xưởng sản xuất',1),(2,'DISTRIBUTION','Phân phối nhôm khối',0);
INSERT INTO `app_settings` (`setting_key`, `setting_value`, `updated_at`) VALUES ('backup.directory','',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('backup.retention_days','30',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('backup.time','22:00',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.categories_title','Mặt hàng đang cung cấp',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.contact_description','Điền thông tin bên cạnh. Cửa hàng sẽ gọi lại trong giờ làm việc để xác nhận khối lượng, kích thước và báo giá.',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.contact_title','Nhận báo giá',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.cta_header','Nhận báo giá',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.cta_primary','Để lại số điện thoại',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.form_again_label','Gửi thêm',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.form_submit_label','Gửi thông tin',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.form_success_description','Cửa hàng sẽ gọi lại sớm. Nếu cần gấp, hãy gọi trực tiếp số điện thoại bên cạnh.',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.form_success_title','Đã nhận thông tin của bạn',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.hero_subtitle','Cửa hàng cung cấp nhôm loại 1, loại 2, phụ kiện và khuôn cửa cho thợ và công trình. Để lại số điện thoại, chúng tôi gọi lại xác nhận khối lượng và chốt giá ngay.',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.hero_title','Nhôm cửa, nhôm hộp — báo giá trong 15 phút',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.privacy_note','Thông tin của bạn chỉ dùng để liên hệ tư vấn, không chia sẻ cho bên thứ ba.',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.strength_1_text','Đủ loại 1, loại 2, phụ kiện cửa, khuôn cửa theo yêu cầu.',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.strength_1_title','Nhôm đúng loại',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.strength_2_text','Nhập trực tiếp, giấy tờ đầy đủ, bảo hành rõ ràng.',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.strength_2_title','Hàng có nguồn gốc',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.strength_3_text','Cắt, đột lỗ, hoàn thiện theo bản vẽ. Sai kích thước không tính tiền.',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.strength_3_title','Cắt theo kích thước',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.strength_4_text','Gọi lại xác nhận khối lượng và báo giá chốt ngay khi nhận thông tin.',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('landing.strength_4_title','Báo giá trong 15 phút',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('shop.address','',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('shop.name','Cửa hàng nhôm',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('shop.phone','',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),('timezone','Asia/Ho_Chi_Minh',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00'));
INSERT INTO `attendance_policies` (`id`, `effective_from`, `effective_to`, `standard_start_time`, `standard_end_time`, `break_minutes`, `late_grace_minutes`, `early_leave_grace_minutes`, `rounding_minutes`, `half_day_threshold_hours`, `full_day_credited_days`, `half_day_credited_days`, `overnight_shift_allowed`, `notes`, `created_at`) VALUES (1,'2026-01-01',NULL,'08:00:00','17:00:00',60,0,0,1,4.00,1.00,0.50,1,'Cấu hình mặc định. Kỳ công đã chốt giữ số liệu riêng, không đọc lại cấu hình mới.',strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00'));
