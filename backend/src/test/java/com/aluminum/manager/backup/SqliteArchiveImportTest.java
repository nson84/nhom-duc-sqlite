package com.aluminum.manager.backup;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.config.SqliteDatabase;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SqliteArchiveImportTest {
    @Test
    void rejectsTheCustomerIndexUpgradeWithoutChangingConflictingRows(@TempDir Path directory) throws Exception {
        var source = SqliteDatabase.at(directory.resolve("customer-conflicts.sqlite"));
        Flyway.configure().dataSource(source).locations("classpath:db/sqlite").target("48").load().migrate();
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            statement.execute("INSERT INTO customers (id, shop_id, name) VALUES (101, 1, 'Nhôm Đức'), (102, 1, 'nhôm đức')");
        }
        var migration = Flyway.configure().dataSource(source).locations("classpath:db/sqlite").load();
        assertThrows(org.flywaydb.core.api.FlywayException.class, migration::migrate);
        try (var connection = source.getConnection(); var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT id, name FROM customers ORDER BY id")) {
            assertTrue(rows.next());
            assertEquals(101, rows.getInt(1));
            assertEquals("Nhôm Đức", rows.getString(2));
            assertTrue(rows.next());
            assertEquals(102, rows.getInt(1));
            assertEquals("nhôm đức", rows.getString(2));
            assertFalse(rows.next());
        }
    }

    @Test
    void restoresLegacyProductOrderOnMigratedSchema(@TempDir Path directory) throws Exception {
        var source = SqliteDatabase.at(directory.resolve("restore.sqlite"));
        Flyway.configure().dataSource(source).locations("classpath:db/sqlite").load().migrate();
        try (var connection = source.getConnection(); var statement = connection.createStatement()) {
            assertEquals(5, SqliteArchiveImport.importArchive(connection, """
                    DELETE FROM `shops`;
                    INSERT INTO `products` (`id`, `product_code`, `name`, `base_unit_name`, `reference_purchase_price`, `shop_id`) VALUES (4, 'NHOM', 'Nhôm', 'kg', 999999999999999.9999, 7);
                    INSERT INTO `shops` (`id`, `code`, `name`, `has_payroll`) VALUES (7, 'MANUFACTURING', 'Xưởng', TRUE);
                    DELETE FROM `product_units`;
                    INSERT INTO `product_units` (`id`, `product_id`, `unit_name`, `factor_to_base`, `is_base_unit`, `is_default_selling_unit`) VALUES (10, 4, 'kg', 1.00000000, TRUE, TRUE);
                    """));
            try (var rows = statement.executeQuery("""
                    SELECT p.reference_purchase_price, u.id, u.factor_to_base, u.base_unit_guard
                    FROM products p JOIN product_units u ON u.product_id = p.id
                    """)) {
                assertTrue(rows.next());
                assertEquals("999999999999999.9999", rows.getString(1));
                assertEquals(10, rows.getLong(2));
                assertEquals("1.00000000", rows.getString(3));
                assertEquals(4, rows.getLong(4));
                assertFalse(rows.next());
            }
            assertRestoredSettings(connection);
        }
    }

    @Test
    void importsOutOfOrderRowsAndPreservesExactValuesAcrossLegacyDeletes() throws Exception {
        try (var connection = fixture(); var statement = connection.createStatement()) {
            assertEquals(4, SqliteArchiveImport.importArchive(connection, """
                    -- ALUMINUM_MANAGER_BACKUP_V2
                    SET FOREIGN_KEY_CHECKS = 0;
                    DELETE FROM `parents`;
                    DELETE FROM `children`;
                    INSERT INTO `children` (`id`, `parent_id`, `amount`, `enabled`, `name`, `bytes`, `note`) VALUES (7, 9, 9000000000000.000001, TRUE, 'Nhôm O\\'Brien', X'00ff', NULL);
                    INSERT INTO `parents` (`id`) VALUES (9);
                    SET FOREIGN_KEY_CHECKS = 1;
                    """));

            try (var rows = statement.executeQuery("SELECT * FROM children")) {
                assertTrue(rows.next());
                assertEquals(7, rows.getLong("id"));
                assertEquals(9, rows.getLong("parent_id"));
                assertEquals("9000000000000.000001", rows.getString("amount"));
                assertEquals(1, rows.getInt("enabled"));
                assertEquals("Nhôm O'Brien", rows.getString("name"));
                assertArrayEquals(new byte[] {0, -1}, rows.getBytes("bytes"));
                assertNull(rows.getString("note"));
                assertFalse(rows.next());
            }
            assertRestoredSettings(connection);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.0000001", "10000000000000.000000", "1e1000000000", "1e-1000000000"})
    void rejectsInexactDecimalsAndRollsBackPriorChanges(String value) throws Exception {
        try (var connection = fixture()) {
            String archive = "DELETE FROM `parents`;\n"
                    + "INSERT INTO `parents` (`id`) VALUES (8);\n"
                    + "INSERT INTO `children` (`id`, `parent_id`, `amount`) VALUES (7, 8, " + value + ");\n";
            assertThrows(IOException.class, () -> SqliteArchiveImport.importArchive(connection, archive));
            assertSeedRemains(connection);
        }
    }

    @Test
    void rollsBackIfForeignKeyCheckFailsOrArchiveTargetsSystemTable() throws Exception {
        try (var connection = fixture()) {
            assertThrows(IOException.class, () -> SqliteArchiveImport.importArchive(connection, """
                    DELETE FROM `parents`;
                    INSERT INTO `children` (`id`, `parent_id`, `amount`) VALUES (7, 9, 1);
                    """));
            assertSeedRemains(connection);
            assertThrows(IOException.class, () -> SqliteArchiveImport.importArchive(connection, "DELETE FROM `sqlite_schema`;"));
            assertSeedRemains(connection);
        }
    }

    private static Connection fixture() throws SQLException {
        var connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        try (var statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("CREATE TABLE parents (id INTEGER PRIMARY KEY)");
            statement.execute("""
                    CREATE TABLE children (
                        id INTEGER PRIMARY KEY, parent_id INTEGER REFERENCES parents(id),
                        amount DECIMAL_TEXT(19,6), enabled INTEGER, name TEXT, bytes BLOB, note TEXT
                    )
                    """);
            statement.execute("INSERT INTO parents VALUES (1)");
            return connection;
        } catch (SQLException ex) {
            connection.close();
            throw ex;
        }
    }

    private static void assertSeedRemains(Connection connection) throws SQLException {
        assertRestoredSettings(connection);
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT id FROM parents")) {
            assertTrue(rows.next());
            assertEquals(1, rows.getInt(1));
            assertFalse(rows.next());
        }
    }

    private static void assertRestoredSettings(Connection connection) throws SQLException {
        assertTrue(connection.getAutoCommit());
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("PRAGMA foreign_keys")) {
            assertTrue(rows.next());
            assertEquals(1, rows.getInt(1));
        }
    }
}
