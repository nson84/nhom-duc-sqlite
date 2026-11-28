package com.aluminum.manager.backup;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Imports the legacy archive into an isolated SQLite database prepared by the caller. */
final class SqliteArchiveImport {
    private static final Pattern DELETE = Pattern.compile("DELETE FROM `([a-z_][a-z0-9_]*)`;");
    private static final Pattern DECIMAL_TEXT = Pattern.compile("DECIMAL_TEXT\\((\\d+),\\s*(\\d+)\\)");

    private SqliteArchiveImport() {}

    static int importArchive(Connection connection, String dump) throws SQLException, IOException {
        if (!connection.getAutoCommit()) {
            throw new SQLException("Khôi phục SQLite cần kết nối riêng ngoài giao dịch");
        }
        try (Statement statement = connection.createStatement()) {
            boolean foreignKeysEnabled;
            try (var rows = statement.executeQuery("PRAGMA foreign_keys")) {
                if (!rows.next()) throw new SQLException("Kết nối không hỗ trợ khóa ngoại SQLite");
                foreignKeysEnabled = rows.getBoolean(1);
            }
            statement.execute("PRAGMA foreign_keys = OFF");
            try {
                connection.setAutoCommit(false);
                try {
                    int count = loadRows(connection, statement, dump);
                    verify(statement);
                    connection.commit();
                    return count;
                } catch (SQLException | IOException | RuntimeException failure) {
                    try {
                        connection.rollback();
                    } catch (SQLException rollbackFailure) {
                        failure.addSuppressed(rollbackFailure);
                        // Closing an uncertain connection prevents changing auto-commit from committing partial data.
                        try {
                            connection.close();
                        } catch (SQLException closeFailure) {
                            failure.addSuppressed(closeFailure);
                        }
                    }
                    throw failure;
                }
            } finally {
                if (!connection.isClosed()) {
                    connection.setAutoCommit(true);
                    statement.execute("PRAGMA foreign_keys = " + (foreignKeysEnabled ? "ON" : "OFF"));
                }
            }
        }
    }

    private static int loadRows(Connection connection, Statement statement, String dump) throws SQLException, IOException {
        Map<String, Map<String, String>> columnsByTable = new HashMap<>();
        Map<String, Long> expectedRows = new HashMap<>();
        int count = 0;
        var lines = dump.lines().iterator();
        while (lines.hasNext()) {
            String line = lines.next().trim();
            var insert = BackupSqlPolicy.validate(line);
            if (insert != null) {
                var columns = columns(connection, columnsByTable, insert.table());
                String names = String.join(", ", insert.columns().stream().map(SqliteArchiveImport::quote).toList());
                String placeholders = String.join(", ", Collections.nCopies(insert.columns().size(), "?"));
                try (var query = connection.prepareStatement(
                        "INSERT INTO main." + quote(insert.table()) + " (" + names + ") VALUES (" + placeholders + ")")) {
                    bindRow(query, insert, columns);
                    if (query.executeUpdate() != 1) throw new IOException("Không nhập đủ một dòng: " + insert.table());
                }
                expectedRows.merge(insert.table(), 1L, Long::sum);
                count++;
                continue;
            }
            var delete = DELETE.matcher(line);
            if (delete.matches()) {
                String table = delete.group(1);
                columns(connection, columnsByTable, table);
                statement.executeUpdate("DELETE FROM main." + quote(table));
                expectedRows.put(table, 0L);
                count++;
            }
        }
        if (count == 0) throw new IOException("Không có dữ liệu để khôi phục SQLite");
        for (var expected : expectedRows.entrySet()) {
            try (var rows = statement.executeQuery("SELECT COUNT(*) FROM main." + quote(expected.getKey()))) {
                if (!rows.next() || rows.getLong(1) != expected.getValue()) {
                    throw new IOException("Số dòng khôi phục không khớp: " + expected.getKey());
                }
            }
        }
        return count;
    }

    private static Map<String, String> columns(
            Connection connection, Map<String, Map<String, String>> cache, String table) throws SQLException, IOException {
        var cached = cache.get(table);
        if (cached != null) return cached;
        if (table.startsWith("sqlite_")) throw new IOException("Không thể nhập vào bảng nội bộ SQLite");
        try (var query = connection.prepareStatement("SELECT 1 FROM main.sqlite_schema WHERE name = ? AND type = 'table'")) {
            query.setString(1, table);
            try (var rows = query.executeQuery()) {
                if (!rows.next()) throw new IOException("Không tìm thấy bảng SQLite trong bản sao: " + table);
            }
        }
        Map<String, String> columns = new HashMap<>();
        try (var query = connection.prepareStatement("SELECT name, type FROM pragma_table_xinfo(?, 'main') WHERE hidden = 0")) {
            query.setString(1, table);
            try (var rows = query.executeQuery()) {
                while (rows.next()) columns.put(rows.getString(1), rows.getString(2).toUpperCase(Locale.ROOT));
            }
        }
        cache.put(table, columns);
        return columns;
    }

    private static void bindRow(PreparedStatement query, BackupSqlPolicy.Insert insert, Map<String, String> columns)
            throws SQLException, IOException {
        List<String> names = insert.columns();
        for (int i = 0; i < names.size(); i++) {
            String type = columns.get(names.get(i));
            String field = insert.table() + "." + names.get(i);
            if (type == null) throw new IOException("Không tìm thấy cột ghi được trong SQLite: " + field);
            bindValue(query, i + 1, type, insert.values().get(i), field);
        }
    }

    private static void bindValue(PreparedStatement query, int index, String type, Object value, String field)
            throws SQLException, IOException {
        if (value == null) {
            query.setNull(index, Types.NULL);
            return;
        }
        var decimal = DECIMAL_TEXT.matcher(type);
        try {
            if (decimal.matches()) {
                if (!(value instanceof BigDecimal number)) throw new ArithmeticException();
                int precision = Integer.parseInt(decimal.group(1));
                int scale = Integer.parseInt(decimal.group(2));
                // Reject extreme exponents before BigDecimal materializes a power of ten.
                if (number.signum() != 0 && (long) number.precision() - number.scale() > precision - scale) {
                    throw new ArithmeticException();
                }
                BigDecimal compact = number.stripTrailingZeros();
                if (compact.scale() > scale) throw new ArithmeticException();
                query.setString(index, compact.setScale(scale, RoundingMode.UNNECESSARY).toPlainString());
            } else if (value instanceof BigDecimal number) {
                query.setLong(index, number.longValueExact());
            } else if (value instanceof Boolean flag) {
                query.setInt(index, flag ? 1 : 0);
            } else if (value instanceof String text) {
                query.setString(index, text);
            } else if (value instanceof byte[] bytes) {
                query.setBytes(index, bytes);
            } else {
                throw new IOException("Kiểu dữ liệu trong bản sao chưa được hỗ trợ: " + field);
            }
        } catch (ArithmeticException ex) {
            throw new IOException("Không thể nhập chính xác giá trị số vào SQLite: " + field, ex);
        }
    }

    private static void verify(Statement statement) throws SQLException, IOException {
        try (var rows = statement.executeQuery("PRAGMA main.foreign_key_check")) {
            if (rows.next()) throw new IOException("Khóa ngoại trong dữ liệu SQLite không hợp lệ: " + rows.getString(1));
        }
        try (var rows = statement.executeQuery("PRAGMA main.integrity_check")) {
            if (!rows.next() || !"ok".equals(rows.getString(1)) || rows.next()) {
                throw new IOException("Không xác minh được tính toàn vẹn của dữ liệu SQLite");
            }
        }
    }

    private static String quote(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }
}
