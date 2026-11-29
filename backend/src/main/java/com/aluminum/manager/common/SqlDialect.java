package com.aluminum.manager.common;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.springframework.jdbc.core.JdbcTemplate;

public final class SqlDialect {

	private static final DateTimeFormatter SQLITE_TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS");

	private SqlDialect() {
	}

	public static String bindDate(LocalDate date) {
		return date == null ? null : date.toString();
	}

	public static String bindDateTime(LocalDateTime dateTime) {
		return dateTime == null ? null : SQLITE_TIMESTAMP.format(dateTime);
	}

	public static String nowExpr() {
		return "strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')";
	}

	public static String monthEndExpr(String yearColumn, String monthColumn) {
		return "date(printf('%04d-%02d-01', " + yearColumn + ", " + monthColumn + "), '+1 month', '-1 day')";
	}

	public static LocalDate readDate(ResultSet rs, String column) throws SQLException {
		return parseDate(rs.getString(column));
	}

	public static LocalDate readDate(ResultSet rs, int index) throws SQLException {
		return parseDate(rs.getString(index));
	}

	public static LocalDateTime readDateTime(ResultSet rs, String column) throws SQLException {
		return parseDateTime(rs.getString(column));
	}

	public static LocalDateTime readDateTime(ResultSet rs, int index) throws SQLException {
		return parseDateTime(rs.getString(index));
	}

	public static Long readNullableLong(ResultSet rs, String column) throws SQLException {
		Object value = rs.getObject(column);
		return value == null ? null : ((Number) value).longValue();
	}

	public static Long readNullableLong(ResultSet rs, int index) throws SQLException {
		Object value = rs.getObject(index);
		return value == null ? null : ((Number) value).longValue();
	}

	public static LocalDateTime queryDateTime(JdbcTemplate jdbc, String sql, Object... args) {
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
