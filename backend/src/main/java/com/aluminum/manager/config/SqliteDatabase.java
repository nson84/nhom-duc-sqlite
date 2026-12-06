package com.aluminum.manager.config;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator;
import org.springframework.jdbc.support.SQLExceptionTranslator;
import org.sqlite.Collation;
import org.sqlite.Function;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteDataSource;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

@Configuration(proxyBeanMethods = false)
public class SqliteDatabase {
    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");

    @Bean
    SQLiteDataSource dataSource(@Value("${aluminum.sqlite.path}") Path path) throws IOException {
        return at(path);
    }

    @Bean
    static BeanPostProcessor sqliteJdbcExceptionTranslator() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof JdbcTemplate jdbc && jdbc.getDataSource() != null) {
                    jdbc.setExceptionTranslator(exceptionTranslator(jdbc.getDataSource()));
                }
                return bean;
            }
        };
    }

    public static SQLExceptionTranslator exceptionTranslator(DataSource dataSource) {
        var fallback = new SQLErrorCodeSQLExceptionTranslator(dataSource);
        return (task, sql, ex) -> {
            if (ex instanceof SQLiteException sqliteEx) {
                SQLiteErrorCode code = sqliteEx.getResultCode();
                String message = sqliteEx.getMessage() == null ? "" : sqliteEx.getMessage();
                if (code == SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE
                        || code == SQLiteErrorCode.SQLITE_CONSTRAINT_PRIMARYKEY
                        || message.contains("UNIQUE constraint failed")
                        || message.contains("PRIMARY KEY constraint failed")) {
                    return new DuplicateKeyException(task + "; SQL [" + sql + "]", ex);
                }
                if (code == SQLiteErrorCode.SQLITE_CONSTRAINT
                        || code == SQLiteErrorCode.SQLITE_CONSTRAINT_FOREIGNKEY
                        || code == SQLiteErrorCode.SQLITE_CONSTRAINT_CHECK
                        || code == SQLiteErrorCode.SQLITE_CONSTRAINT_NOTNULL
                        || code == SQLiteErrorCode.SQLITE_CONSTRAINT_TRIGGER) {
                    return new DataIntegrityViolationException(task + "; SQL [" + sql + "]", ex);
                }
                if (code == SQLiteErrorCode.SQLITE_BUSY || code == SQLiteErrorCode.SQLITE_LOCKED) {
                    return new CannotAcquireLockException(task + "; SQL [" + sql + "]", ex);
                }
            }
            return fallback.translate(task, sql, ex);
        };
    }

    public static SQLiteDataSource at(Path path) throws IOException {
        Path file = path.toAbsolutePath().normalize();
        Files.createDirectories(file.getParent());
        var settings = new SQLiteConfig();
        settings.enforceForeignKeys(true);
        settings.setBusyTimeout(5000);
        settings.setDateClass("TEXT");
        settings.setDateStringFormat("yyyy-MM-dd HH:mm:ss.SSS");
        settings.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
        var source = new SQLiteDataSource(settings) {
            @Override
            public SQLiteConnection getConnection(String username, String password) throws SQLException {
                SQLiteConnection connection = super.getConnection(username, password);
                try {
                    Collation.create(connection, "customer_name", new Collation() {
                        @Override
                        protected int xCompare(String first, String second) {
                            return customerNameKey(first).compareTo(customerNameKey(second));
                        }
                    });
                    Function.create(connection, "search_key", new Function() {
                        @Override
                        protected void xFunc() throws SQLException {
                            String value = value_text(0);
                            result(value == null ? "" : customerNameKey(value));
                        }
                    });
                    registerDecimalFunctions(connection);
                    return connection;
                } catch (SQLException | RuntimeException ex) {
                    try {
                        connection.close();
                    } catch (SQLException closeError) {
                        ex.addSuppressed(closeError);
                    }
                    throw ex;
                }
            }
        };
        source.setUrl("jdbc:sqlite:" + file);
        return source;
    }

    private static String customerNameKey(String value) {
        String decomposed = Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return COMBINING_MARKS.matcher(decomposed).replaceAll("").replace('đ', 'd');
    }

    private static void registerDecimalFunctions(SQLiteConnection connection) throws SQLException {
        Collation.create(connection, "decimal_text", new Collation() {
            @Override
            protected int xCompare(String first, String second) {
                return new BigDecimal(first).compareTo(new BigDecimal(second));
            }
        });
        Function.create(connection, "decimal_fits", new Function() {
            @Override
            protected void xFunc() throws SQLException {
                String value = value_text(0);
                if (value == null) {
                    result(1);
                    return;
                }
                int precision = value_int(1);
                int scale = value_int(2);
                try {
                    BigDecimal decimal = new BigDecimal(value);
                    if (decimal.precision() - (long) decimal.scale() > precision - scale
                            || decimal.stripTrailingZeros().scale() > scale) {
                        result(0);
                        return;
                    }
                    result(decimal.setScale(scale, RoundingMode.UNNECESSARY).precision() <= precision ? 1 : 0);
                } catch (NumberFormatException | ArithmeticException ex) {
                    result(0);
                }
            }
        }, 3, Function.FLAG_DETERMINISTIC);
        decimalFunction(connection, "decimal_compare", (first, second) -> Integer.toString(first.compareTo(second)));
        decimalFunction(connection, "decimal_add", (first, second) -> first.add(second).toPlainString());
        decimalFunction(connection, "decimal_subtract", (first, second) -> first.subtract(second).toPlainString());
        decimalFunction(connection, "decimal_multiply", (first, second) -> first.multiply(second).toPlainString());
        decimalFunction(connection, "decimal_max", (first, second) -> first.max(second).toPlainString());
        decimalFunction(connection, "decimal_min", (first, second) -> first.min(second).toPlainString());
        Function.create(connection, "decimal_divide", new Function() {
            @Override
            protected void xFunc() throws SQLException {
                String first = value_text(0);
                String second = value_text(1);
                if (first == null || second == null || new BigDecimal(second).signum() == 0) result();
                else result(new BigDecimal(first).divide(new BigDecimal(second), value_int(2), RoundingMode.HALF_UP).toPlainString());
            }
        }, 3, Function.FLAG_DETERMINISTIC);
        Function.create(connection, "decimal_sum", new Function.Window() {
            private BigDecimal total = BigDecimal.ZERO;
            private long count;

            @Override
            protected void xStep() throws SQLException {
                String value = value_text(0);
                if (value != null) {
                    total = total.add(new BigDecimal(value));
                    count++;
                }
            }

            @Override
            protected void xInverse() throws SQLException {
                String value = value_text(0);
                if (value != null) {
                    total = total.subtract(new BigDecimal(value));
                    count--;
                }
            }

            @Override
            protected void xValue() throws SQLException {
                if (count == 0) result();
                else result(total.toPlainString());
            }

            @Override
            protected void xFinal() throws SQLException {
                xValue();
            }
        }, 1, Function.FLAG_DETERMINISTIC);
        Function.create(connection, "decimal_round", new Function() {
            @Override
            protected void xFunc() throws SQLException {
                String value = value_text(0);
                if (value == null) result();
                else result(new BigDecimal(value).setScale(value_int(1), RoundingMode.HALF_UP).toPlainString());
            }
        }, 2, Function.FLAG_DETERMINISTIC);
    }

    private interface DecimalOperation {
        String apply(BigDecimal first, BigDecimal second);
    }

    private static void decimalFunction(SQLiteConnection connection, String name, DecimalOperation operation) throws SQLException {
        Function.create(connection, name, new Function() {
            @Override
            protected void xFunc() throws SQLException {
                String first = value_text(0);
                String second = value_text(1);
                if (first == null || second == null) {
                    result();
                } else if ("decimal_compare".equals(name)) {
                    result(Integer.parseInt(operation.apply(new BigDecimal(first), new BigDecimal(second))));
                } else {
                    result(operation.apply(new BigDecimal(first), new BigDecimal(second)));
                }
            }
        }, 2, Function.FLAG_DETERMINISTIC);
    }
}
