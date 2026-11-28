package com.aluminum.manager.common;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

public final class SqlDialect {

	private static final DateTimeFormatter SQLITE_TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS");
	private static final java.util.regex.Pattern ROW_LOCK = java.util.regex.Pattern.compile(
			"\\s+FOR\\s+(?:UPDATE|SHARE)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);

	private SqlDialect() {
	}

	public static boolean isSqlite(JdbcTemplate jdbc) {
		if (jdbc == null) {
			return false;
		}
		try {
			return isSqlite(jdbc.getDataSource());
		} catch (RuntimeException ex) {
			return false;
		}
	}

	public static boolean isSqlite(DataSource dataSource) {
		return dataSource instanceof SQLiteDataSource;
	}

	/** Removes MySQL row locks on SQLite, where IMMEDIATE transactions already serialize writes. */
	public static String lock(boolean sqlite, String sql) {
		return sqlite ? ROW_LOCK.matcher(sql).replaceAll("") : sql;
	}

	public static Object bindDate(boolean sqlite, LocalDate date) {
		if (date == null) {
			return null;
		}
		return sqlite ? date.toString() : date;
	}

	public static Object bindSqlDate(boolean sqlite, LocalDate date) {
		if (date == null) {
			return null;
		}
		return sqlite ? date.toString() : Date.valueOf(date);
	}

	public static Object bindTimestamp(boolean sqlite, LocalDateTime dateTime) {
		if (dateTime == null) {
			return null;
		}
		return sqlite ? SQLITE_TIMESTAMP.format(dateTime) : Timestamp.valueOf(dateTime);
	}

	public static Object bindDateTime(boolean sqlite, LocalDateTime dateTime) {
		if (dateTime == null) {
			return null;
		}
		return sqlite ? SQLITE_TIMESTAMP.format(dateTime) : dateTime;
	}

	public static String nowExpr(boolean sqlite) {
		return sqlite ? "strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')" : "NOW(3)";
	}

	public static String monthEndExpr(boolean sqlite, String yearColumn, String monthColumn) {
		return sqlite
				? "date(printf('%04d-%02d-01', " + yearColumn + ", " + monthColumn + "), '+1 month', '-1 day')"
				: "LAST_DAY(MAKEDATE(" + yearColumn + ", 1) + INTERVAL (" + monthColumn + " - 1) MONTH)";
	}

	public static LocalDate readDate(boolean sqlite, ResultSet rs, String column) throws SQLException {
		if (sqlite) {
			return parseDate(rs.getString(column));
		}
		Date value = rs.getDate(column);
		return value == null ? null : value.toLocalDate();
	}

	public static LocalDate readDate(boolean sqlite, ResultSet rs, int index) throws SQLException {
		if (sqlite) {
			return parseDate(rs.getString(index));
		}
		Date value = rs.getDate(index);
		return value == null ? null : value.toLocalDate();
	}

	public static LocalDateTime readDateTime(boolean sqlite, ResultSet rs, String column) throws SQLException {
		if (sqlite) {
			return parseDateTime(rs.getString(column));
		}
		Timestamp value = rs.getTimestamp(column);
		return value == null ? null : value.toLocalDateTime();
	}

	public static LocalDateTime readDateTime(boolean sqlite, ResultSet rs, int index) throws SQLException {
		if (sqlite) {
			return parseDateTime(rs.getString(index));
		}
		Timestamp value = rs.getTimestamp(index);
		return value == null ? null : value.toLocalDateTime();
	}

	public static Long readNullableLong(ResultSet rs, String column) throws SQLException {
		Object value = rs.getObject(column);
		return value == null ? null : ((Number) value).longValue();
	}

	public static Long readNullableLong(ResultSet rs, int index) throws SQLException {
		Object value = rs.getObject(index);
		return value == null ? null : ((Number) value).longValue();
	}

	public static LocalDateTime queryDateTime(boolean sqlite, JdbcTemplate jdbc, String sql, Object... args) {
		if (!sqlite) {
			Timestamp value = jdbc.queryForObject(sql, Timestamp.class, args);
			return value == null ? null : value.toLocalDateTime();
		}
		return parseDateTime(jdbc.queryForObject(sql, String.class, args));
	}

	public static BigDecimal scale(BigDecimal value, int scale) {
		return value == null ? null : value.setScale(scale, RoundingMode.HALF_UP);
	}

	public static BigDecimal scaleMoney(BigDecimal value) {
		return scale(value, 4);
	}

	public static BigDecimal scaleQty(BigDecimal value) {
		return scale(value, 6);
	}

	public static LocalDate parseDate(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		String text = raw.trim();
		if (text.length() >= 10 && text.charAt(4) == '-' && text.charAt(7) == '-') {
			return LocalDate.parse(text.substring(0, 10));
		}
		if (text.matches("-?\\d+")) {
			return Instant.ofEpochMilli(Long.parseLong(text)).atZone(ZoneId.systemDefault()).toLocalDate();
		}
		return LocalDate.parse(text);
	}

	public static LocalDateTime parseDateTime(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		String text = raw.trim();
		if (text.matches("-?\\d+")) {
			return Instant.ofEpochMilli(Long.parseLong(text)).atZone(ZoneId.systemDefault()).toLocalDateTime();
		}
		if (text.length() == 10 && text.charAt(4) == '-' && text.charAt(7) == '-') {
			return LocalDate.parse(text).atStartOfDay();
		}
		return LocalDateTime.parse(text.replace(' ', 'T'));
	}
}
