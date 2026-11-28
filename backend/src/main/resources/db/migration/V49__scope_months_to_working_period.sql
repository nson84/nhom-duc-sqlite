ALTER TABLE shop_month_periods DROP PRIMARY KEY, ADD PRIMARY KEY (shop_id, month_start, period_year);
ALTER TABLE monthly_books DROP PRIMARY KEY, ADD PRIMARY KEY (shop_id, month_start, period_year);
