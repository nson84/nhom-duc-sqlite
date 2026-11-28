package com.aluminum.manager.backup;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BackupSqlPolicyTest {
    @ParameterizedTest @ValueSource(strings = {
            "USE aluminum_app;", "DROP DATABASE aluminum_app;",
            "INSERT INTO `aluminum_app`.`app_settings` (`setting_key`) VALUES ('x');",
            "INSERT INTO `app_settings` (`setting_key`) VALUES (LOAD_FILE('/private'));",
            "INSERT INTO `app_settings` (`setting_key`) VALUES ('x'); DELETE FROM `products`;",
            "INSERT INTO `app_settings` (`setting_key`) VALUES ('unfinished);",
            "INSERT INTO `app_settings` (`setting_key`) VALUES (?);",
            "INSERT INTO `app_settings` (`setting_key`) VALUES (X'0');",
            "INSERT INTO `app_settings` (`setting_key`) VALUES (1, 2);",
            "SET FOREIGN_KEY_CHECKS = 0; USE aluminum_app;"
    }) void refusesCommandsThatCanEscapeStagingOrExecuteExpressions(String line) {
        assertThrows(java.io.IOException.class, () -> BackupSqlPolicy.validate(line));
    }

    @ParameterizedTest @ValueSource(strings = {
            "SET FOREIGN_KEY_CHECKS = 0;", "SET FOREIGN_KEY_CHECKS = 1;", "DELETE FROM `app_settings`;",
            "INSERT INTO `app_settings` (`setting_key`, `setting_value`) VALUES ('shop.name', 'Nhôm Đức');",
            "INSERT INTO `products` (`id`, `name`, `description`) VALUES (1, 'O\\'Brien', 'ghi chú; USE x; \\n');",
            "INSERT INTO `admin_users` (`id`, `is_active`, `historical_username`) VALUES (101, FALSE, 'Hải');",
            "INSERT INTO `app_settings` (`setting_key`, `setting_value`) VALUES ('binary', X'00ff');",
            "INSERT INTO `products` (`id`, `name`, `description`) VALUES (1.25E+3, 'Nhôm', NULL);"
    }) void permitsOnlyGeneratedDumpStatementsAndLiteralValues(String line) {
        assertDoesNotThrow(() -> BackupSqlPolicy.validate(line));
    }

    @Test void decodesExactDecimalAndEscapedData() throws Exception {
        var insert = BackupSqlPolicy.parseInsert(
                "INSERT INTO `fixture` (`amount`, `note`, `binary`, `deleted`, `enabled`) "
                        + "VALUES (100000000000000.0001, 'Nhôm, O\\'Brien\\nD:\\\\ảnh', X'00ff', NULL, TRUE);");
        assertEquals("fixture", insert.table());
        assertEquals(List.of("amount", "note", "binary", "deleted", "enabled"), insert.columns());
        assertEquals(new BigDecimal("100000000000000.0001"), insert.values().get(0));
        assertEquals("Nhôm, O'Brien\nD:\\ảnh", insert.values().get(1));
        assertArrayEquals(new byte[] {0, -1}, (byte[]) insert.values().get(2));
        assertNull(insert.values().get(3));
        assertEquals(true, insert.values().get(4));
    }

    @Test void handlesLargeTextWithoutRecursiveMatching() throws Exception {
        String note = "ả".repeat(100_000);
        var insert = BackupSqlPolicy.parseInsert("INSERT INTO `fixture` (`note`) VALUES ('" + note + "');");
        assertEquals(note, insert.values().get(0));
    }
}
