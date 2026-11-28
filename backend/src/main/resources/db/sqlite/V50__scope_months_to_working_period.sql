CREATE TABLE shop_month_periods_by_period (
    shop_id bigint NOT NULL REFERENCES shops(id),
    month_start date NOT NULL,
    period_year smallint NOT NULL,
    closed_at datetime(3),
    opened_at datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    PRIMARY KEY (shop_id, month_start, period_year)
);
INSERT INTO shop_month_periods_by_period SELECT shop_id, month_start, period_year, closed_at, opened_at FROM shop_month_periods;
DROP TABLE shop_month_periods;
ALTER TABLE shop_month_periods_by_period RENAME TO shop_month_periods;

CREATE TABLE monthly_books_by_period (
    shop_id bigint NOT NULL REFERENCES shops(id),
    month_start date NOT NULL,
    period_year smallint NOT NULL,
    snapshot_json longtext NOT NULL,
    closed_at datetime(3) NOT NULL DEFAULT (strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')),
    PRIMARY KEY (shop_id, month_start, period_year)
);
INSERT INTO monthly_books_by_period SELECT shop_id, month_start, period_year, snapshot_json, closed_at FROM monthly_books;
DROP TABLE monthly_books;
ALTER TABLE monthly_books_by_period RENAME TO monthly_books;
