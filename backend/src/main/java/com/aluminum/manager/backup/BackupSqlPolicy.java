package com.aluminum.manager.backup;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/** Recognizes the literal statements written by the archive writer. */
final class BackupSqlPolicy {
    private static final String NAME = "`[a-z_][a-z0-9_]*`";
    private static final Pattern INSERT = Pattern.compile(
            "INSERT INTO (" + NAME + ") \\((" + NAME + "(?:, " + NAME + ")*)\\) VALUES \\((.*)\\);");
    private static final Pattern DELETE = Pattern.compile("DELETE FROM " + NAME + ";");
    private static final Pattern LITERAL = Pattern.compile(
            "NULL|TRUE|FALSE|[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");

    record Insert(String table, List<String> columns, List<Object> values) {}

    static Insert validate(String line) throws IOException {
        if (line.isBlank() || line.startsWith("--")) return null;
        if (line.equals("SET FOREIGN_KEY_CHECKS = 0;") || line.equals("SET FOREIGN_KEY_CHECKS = 1;") || DELETE.matcher(line).matches()) return null;
        return parseInsert(line);
    }

    static Insert parseInsert(String line) throws IOException {
        var insert = INSERT.matcher(line);
        if (!insert.matches()) throw invalid();
        String source = insert.group(3);
        List<String> columns = List.of(insert.group(2).replace("`", "").split(", "));
        List<Object> values = new ArrayList<>(columns.size());
        var literal = LITERAL.matcher(source);
        int position = 0;
        for (int column = 0; column < columns.size(); column++) {
            if (position >= source.length()) throw invalid();
            try {
                if (source.startsWith("X'", position)) {
                    int end = source.indexOf('\'', position + 2);
                    if (end < 0) throw invalid();
                    values.add(HexFormat.of().parseHex(source, position + 2, end));
                    position = end + 1;
                } else if (source.charAt(position) == '\'') {
                    var value = new StringBuilder();
                    position++;
                    while (position < source.length() && source.charAt(position) != '\'') {
                        char current = source.charAt(position++);
                        if (current == '\\') {
                            if (position >= source.length()) throw invalid();
                            value.append(decodeEscape(source.charAt(position++)));
                        } else {
                            value.append(current);
                        }
                    }
                    if (position >= source.length()) throw invalid();
                    position++;
                    values.add(value.toString());
                } else {
                    literal.region(position, source.length());
                    if (!literal.lookingAt()) throw invalid();
                    values.add(switch (literal.group()) {
                        case "NULL" -> null;
                        case "TRUE" -> true;
                        case "FALSE" -> false;
                        default -> new BigDecimal(literal.group());
                    });
                    position = literal.end();
                }
            } catch (IllegalArgumentException ex) {
                throw invalid();
            }
            if (column + 1 < columns.size()) {
                if (position >= source.length() || source.charAt(position++) != ',') throw invalid();
                while (position < source.length() && Character.isWhitespace(source.charAt(position))) position++;
            }
        }
        if (position != source.length()) throw invalid();
        return new Insert(insert.group(1).replace("`", ""), columns, Collections.unmodifiableList(values));
    }

    private static String decodeEscape(char value) {
        return switch (value) {
            case '0' -> "\0";
            case 'b' -> "\b";
            case 'n' -> "\n";
            case 'r' -> "\r";
            case 't' -> "\t";
            case 'Z' -> "\032";
            case '%', '_' -> "\\" + value;
            default -> String.valueOf(value);
        };
    }

    private static IOException invalid() {
        return new IOException("Câu lệnh ngoài định dạng sao lưu an toàn; không được phép thực thi trong phục hồi");
    }
}
