package com.aluminum.manager.dashboard;

import com.aluminum.manager.shop.ShopAccess;
import com.aluminum.manager.shop.ShopContext;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.common.ErrorCode;
import com.aluminum.manager.common.SqlDialect;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Service
public class YearEndBalanceService {
    private final JdbcTemplate jdbc;
    private final boolean sqlite;
    private final ShopAccess shops;

    public YearEndBalanceService(JdbcTemplate jdbc, ShopAccess shops) {
        this.jdbc = jdbc;
        this.sqlite = SqlDialect.isSqlite(jdbc);
        this.shops = shops;
    }

    public record Balance(int year, LocalDate periodFrom, LocalDate periodTo, BigDecimal inventoryKg, BigDecimal inventoryValue,
                          BigDecimal customerDebt, BigDecimal supplierDebt, BigDecimal profit,
                          LocalDateTime closedAt) {}

    public record Period(int year, String periodName, LocalDate periodFrom, LocalDate periodTo, boolean closed,
                         boolean started, boolean endSaved, LocalDate plannedEnd) {}

    public Period selectedWorkingPeriod() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request)) return null;
        String year = request.getRequest().getParameter("workingYear");
        if (year == null || year.isBlank()) return null;
        if (!year.matches("20\\d{2}|2100")) throw invalid("Năm làm việc không hợp lệ");
        return period(Integer.parseInt(year));
    }

    public void requireWorkingDate(LocalDateTime date) {
        requireWorkingDate(date, false, false);
    }

    public void requirePaymentDateCorrection(LocalDateTime date) {
        requireWorkingDate(date, true, true);
    }

    public void requireConfirmedCarryoverPaymentDate(LocalDateTime date) {
        requireWorkingDate(date, true, false);
    }

    public void requireInventoryCountDate(LocalDateTime date) {
        requireWorkingDate(date, true, false);
    }

    public void requireHolidayPlanningDate(LocalDate date) {
        jdbc.queryForObject(SqlDialect.lock(sqlite, "SELECT id FROM shops WHERE id = ? FOR SHARE"), Long.class, shops.currentId());
        Period matching = periodAt(date);
        Period selected = selectedWorkingPeriod();
        if (matching == null || matching.closed()
                || (selected != null && (!selected.started() || selected.closed() || selected.year() != matching.year()))
                || (matching.plannedEnd() != null && date.isAfter(matching.plannedEnd()))) {
            throw invalid("Ngày lễ phải thuộc kỳ làm việc chưa chốt");
        }
        if ("CLOSED".equals(monthStatus(YearMonth.from(date), matching.year(), true))) {
            throw invalid("Tháng " + YearMonth.from(date) + " đã khóa");
        }
    }

    private void requireWorkingDate(LocalDateTime date, boolean allowLockedMonth, boolean correctingPaymentDate) {
        // Closing snapshots lock this same row before reading their business totals.
        jdbc.queryForObject(SqlDialect.lock(sqlite, "SELECT id FROM shops WHERE id = ? FOR SHARE"), Long.class, shops.currentId());
        // Keep the validated month open until this business transaction commits.
        Period matching = periodAt(date.toLocalDate());
        String monthStatus = monthStatus(YearMonth.from(date), matching == null ? null : matching.year(), true);
        if (!"OPEN".equals(monthStatus) && !(allowLockedMonth && "CLOSED".equals(monthStatus)))
            throw invalid("Tháng " + YearMonth.from(date) + ("CLOSED".equals(monthStatus)
                    ? " đã khóa" : " chưa mở") + "; không thể ghi phiếu");
        // A payment may have established a REPEATABLE READ snapshot before waiting for the shop lock.
        Object docDate = SqlDialect.bindDate(sqlite, date.toLocalDate());
        var closed = jdbc.query(SqlDialect.lock(sqlite, "SELECT year_number FROM year_end_balances WHERE shop_id = ? AND period_from <= ? AND period_to >= ? LIMIT 1 FOR SHARE"),
                (rs, i) -> rs.getInt(1), shops.currentId(), docDate, docDate);
        if (!closed.isEmpty()) throw invalid("Ngày phiếu nằm ngoài kỳ đang làm việc hoặc kỳ đã chốt");
        if (!correctingPaymentDate && RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request) {
            String workingMonth = request.getRequest().getParameter("workingMonth");
            if (workingMonth != null && !workingMonth.isBlank()) {
                YearMonth selectedMonth;
                try { selectedMonth = YearMonth.parse(workingMonth); }
                catch (RuntimeException ex) { throw invalid("Tháng làm việc không hợp lệ"); }
                if (!YearMonth.from(date).equals(selectedMonth))
                    throw invalid("Ngày phiếu phải thuộc tháng " + selectedMonth);
            }
        }
        if (matching != null) {
            if (matching.closed() || date.toLocalDate().isAfter(matching.periodTo()))
                throw invalid("Ngày phiếu nằm ngoài kỳ đang làm việc hoặc kỳ đã chốt");
        } else {
            Integer started = jdbc.queryForObject("SELECT COUNT(*) FROM year_period_starts WHERE shop_id = ?",
                    Integer.class, shops.currentId());
            if (started != null && started > 0) throw invalid("Ngày phiếu trước ngày bắt đầu kỳ đầu tiên");
        }
        Period selected = selectedWorkingPeriod();
        if (selected == null) return;
        if (!selected.started()) throw invalid("Hãy lưu ngày bắt đầu năm " + selected.year() + " ở Tổng quan");
        if (selected.closed()) throw invalid("Năm " + selected.year() + " đã chốt; không thể thêm hoặc sửa phiếu");
        if (date.toLocalDate().isBefore(selected.periodFrom()))
            throw invalid("Ngày phiếu không được trước " + selected.periodFrom());
        if (date.toLocalDate().isAfter(selected.periodTo()))
            throw invalid("Ngày phiếu không được sau " + selected.periodTo());
    }

    public Period periodAt(LocalDate date) {
        return jdbc.query("""
                SELECT year_number FROM year_period_starts
                WHERE shop_id = ? AND period_from <= ? ORDER BY period_from DESC LIMIT 1
                """, (rs, i) -> rs.getInt(1), shops.currentId(), SqlDialect.bindDate(sqlite, date))
                .stream().findFirst().map(this::period).orElse(null);
    }

    public String monthStatus(YearMonth month) {
        Period selected = selectedWorkingPeriod();
        return monthStatus(month, selected == null ? null : selected.year(), false);
    }

    public String monthStatus(YearMonth month, int year) {
        return monthStatus(month, year, false);
    }

    public String monthStatusAt(LocalDate date) {
        Period matching = periodAt(date);
        if (matching == null || date.isAfter(matching.periodTo())) return "NOT_OPEN";
        if (matching.closed()) return "CLOSED";
        return monthStatus(YearMonth.from(date), matching.year());
    }

    private String monthStatus(YearMonth month, Integer year, boolean lockForWriteValidation) {
        String sql = "SELECT closed_at FROM shop_month_periods WHERE shop_id = ? AND month_start = ?";
        Object first = SqlDialect.bindDate(sqlite, month.atDay(1));
        Object[] args = year == null ? new Object[]{shops.currentId(), first} : new Object[]{shops.currentId(), first, year};
        sql += year == null ? " ORDER BY period_year DESC LIMIT 1" : " AND period_year = ?";
        return jdbc.query(SqlDialect.lock(sqlite, sql + (lockForWriteValidation ? " FOR SHARE" : "")),
                (rs, i) -> rs.getObject(1) == null ? "OPEN" : "CLOSED", args)
                .stream().findFirst().orElse("NOT_OPEN");
    }

    public boolean isMonthClosed(YearMonth month) {
        return "CLOSED".equals(monthStatus(month));
    }

    @Transactional
    public String openMonth(int year, YearMonth month) {
        jdbc.queryForObject(SqlDialect.lock(sqlite, "SELECT id FROM shops WHERE id = ? FOR UPDATE"), Long.class, shops.currentId());
        Period selected = period(year);
        if (!selected.started() || selected.closed()) throw invalid("Hãy mở kỳ năm trước khi mở tháng");
        LocalDate first = month.atDay(1).isBefore(selected.periodFrom()) ? selected.periodFrom() : month.atDay(1);
        LocalDate last = month.atEndOfMonth().isAfter(selected.periodTo()) ? selected.periodTo() : month.atEndOfMonth();
        if (first.isAfter(last)) throw invalid("Tháng này nằm ngoài kỳ năm đang chọn");
        String status = monthStatus(month, year);
        if ("CLOSED".equals(status)) throw invalid("Tháng đã khóa; không thể mở lại");
        if ("OPEN".equals(status)) return status;
        var otherOpen = jdbc.query("""
                SELECT m.month_start FROM shop_month_periods m
                WHERE m.shop_id = ? AND m.closed_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM year_end_balances y
                                  WHERE y.shop_id = m.shop_id AND y.year_number = m.period_year)
                ORDER BY m.month_start LIMIT 1
                """, (rs, i) -> YearMonth.from(SqlDialect.readDate(sqlite, rs, 1)), shops.currentId());
        if (!otherOpen.isEmpty()) throw invalid("Hãy khóa tháng " + otherOpen.get(0) + " trước khi mở tháng " + month);
        YearMonth firstMonth = YearMonth.from(selected.periodFrom());
        if (!month.equals(firstMonth)) {
            YearMonth prior = month.minusMonths(1);
            if (!"CLOSED".equals(monthStatus(prior, year)))
                throw invalid("Hãy khóa tháng " + prior + " trước khi mở tháng " + month);
        }
        jdbc.update("INSERT INTO shop_month_periods (shop_id, month_start, period_year, opened_at) VALUES (?, ?, ?, "
                        + SqlDialect.nowExpr(sqlite) + ")",
                shops.currentId(), SqlDialect.bindDate(sqlite, month.atDay(1)), year);
        return "OPEN";
    }

    @Transactional
    public boolean reopenMonth(int year, YearMonth month) {
        long shopId = shops.currentId();
        jdbc.queryForObject(SqlDialect.lock(sqlite, "SELECT id FROM shops WHERE id = ? FOR UPDATE"), Long.class, shopId);
        Period selected = period(year);
        LocalDate first = month.atDay(1);
        LocalDate last = month.atEndOfMonth();
        if (!selected.started() || selected.closed() || last.isBefore(selected.periodFrom())
                || first.isAfter(selected.periodTo()))
            throw invalid("Chỉ mở lại tháng trong kỳ năm chưa chốt");
        Object boundFirst = SqlDialect.bindDate(sqlite, first);
        Object rangeStart = SqlDialect.bindDate(sqlite, first.isBefore(selected.periodFrom()) ? selected.periodFrom() : first);
        Boolean hasClosing = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM monthly_books WHERE shop_id = ? AND month_start >= ? AND period_year = ?)
                    OR EXISTS (SELECT 1 FROM year_end_balances WHERE shop_id = ? AND period_to >= ?)
                    OR EXISTS (SELECT 1 FROM distribution_period_closings WHERE shop_id = ? AND period_to >= ?)
                """, Boolean.class, shopId, boundFirst, year, shopId, rangeStart, shopId, rangeStart);
        if (Boolean.TRUE.equals(hasClosing))
            throw invalid("Có bản chốt sổ từ tháng này trở đi; không thể mở lại");
        int changed = jdbc.update("""
                UPDATE shop_month_periods SET closed_at = NULL
                WHERE shop_id = ? AND month_start = ? AND period_year = ? AND closed_at IS NOT NULL
                """, shopId, boundFirst, year);
        if (changed == 0) throw invalid("Chỉ mở lại được tháng đã khóa của kỳ đang chọn");
        return true;
    }

    @Transactional
    public boolean closeMonth(int year, YearMonth month) {
        // Lock before reading drafts: a writer already past validation must finish first.
        jdbc.query(SqlDialect.lock(sqlite, "SELECT shop_id FROM shop_month_periods WHERE shop_id = ? AND month_start = ? AND period_year = ? FOR UPDATE"),
                (rs, i) -> rs.getLong(1), shops.currentId(), SqlDialect.bindDate(sqlite, month.atDay(1)), year);
        Period selected = period(year);
        if (!selected.started() || selected.closed()) throw invalid("Kỳ năm chưa bắt đầu hoặc đã chốt");
        if (!"OPEN".equals(monthStatus(month, year))) throw invalid("Chỉ khóa được tháng đã mở và chưa khóa");
        LocalDate first = month.atDay(1).isBefore(selected.periodFrom()) ? selected.periodFrom() : month.atDay(1);
        LocalDate last = month.atEndOfMonth().isAfter(selected.periodTo()) ? selected.periodTo() : month.atEndOfMonth();
        if (selected.plannedEnd() != null && last.isAfter(selected.plannedEnd())) last = selected.plannedEnd();
        if (first.isAfter(last)) throw invalid("Tháng này nằm ngoài kỳ năm đang chọn");
        if (last.isAfter(LocalDate.now()) || (!selected.endSaved() && last.isBefore(month.atEndOfMonth())))
            throw invalid("Chỉ chốt tháng sau khi hết tháng hoặc đã lưu ngày kết thúc kỳ");
        var drafts = jdbc.query(SqlDialect.lock(sqlite, """
                SELECT id FROM stock_documents WHERE shop_id = ? AND status = 'DRAFT'
                  AND document_date >= ? AND document_date < ?
                LIMIT 1 FOR SHARE
                """), (rs, i) -> rs.getLong(1), shops.currentId(),
                SqlDialect.bindDateTime(sqlite, first.atStartOfDay()),
                SqlDialect.bindDateTime(sqlite, last.plusDays(1).atStartOfDay()));
        if (!drafts.isEmpty()) throw invalid("Còn phiếu nháp trong tháng; hãy xác nhận hoặc hủy trước khi chốt");
        if (ShopContext.MANUFACTURING.equals(ShopContext.code()) && last.equals(month.atEndOfMonth())) {
            Integer payrollClosed = jdbc.queryForObject("SELECT COUNT(*) FROM payroll_periods WHERE period_year = ? AND period_month = ? AND status = 'CLOSED'",
                    Integer.class, month.getYear(), month.getMonthValue());
            if (payrollClosed == null || payrollClosed == 0)
                throw invalid("Hãy chốt kỳ công tháng " + month + " trước khi chốt tháng Xưởng");
        }
        jdbc.update("UPDATE shop_month_periods SET closed_at = " + SqlDialect.nowExpr(sqlite) + " WHERE shop_id = ? AND month_start = ? AND period_year = ? AND closed_at IS NULL",
                shops.currentId(), SqlDialect.bindDate(sqlite, month.atDay(1)), year);
        return true;
    }

    public Period period(int year) {
        return period(year, ShopContext.code());
    }

    @Transactional(readOnly = true)
    public List<Period> listPeriods() {
        long shopId = shops.currentId();
        List<Integer> keys = new java.util.ArrayList<>(jdbc.query("""
                SELECT year_number FROM year_period_starts WHERE shop_id = ?
                UNION SELECT year_number FROM year_end_balances WHERE shop_id = ?
                """, (rs, i) -> rs.getInt(1), shopId, shopId));
        if (ShopContext.MANUFACTURING.equals(ShopContext.code())) {
            keys.addAll(jdbc.query("SELECT year_number FROM factory_year_counts", (rs, i) -> rs.getInt(1)));
        }
        return keys.stream().distinct().map(this::period)
                .sorted(java.util.Comparator.comparing(Period::periodFrom)).toList();
    }

    public Period period(int year, String shopCode) {
        if (year < 2000 || year > 2100) throw invalid("Năm không hợp lệ");
        long shopId = shops.idOf(shopCode);
        var closed = jdbc.query(sqlite ? """
                SELECT b.period_from, b.period_to, COALESCE(s.period_name, 'Năm ' || b.year_number)
                FROM year_end_balances b LEFT JOIN year_period_starts s
                  ON s.shop_id = b.shop_id AND s.year_number = b.year_number
                WHERE b.shop_id = ? AND b.year_number = ?
                """ : """
                SELECT b.period_from, b.period_to, COALESCE(s.period_name, CONCAT('Năm ', b.year_number))
                FROM year_end_balances b LEFT JOIN year_period_starts s
                  ON s.shop_id = b.shop_id AND s.year_number = b.year_number
                WHERE b.shop_id = ? AND b.year_number = ?
                """, (rs, i) -> {
                    LocalDate pFrom = SqlDialect.readDate(sqlite, rs, 1);
                    LocalDate pTo = SqlDialect.readDate(sqlite, rs, 2);
                    return new Period(year, rs.getString(3), pFrom, pTo, true, true, true, pTo);
                }, shopId, year)
                .stream().findFirst().orElse(null);
        if (closed != null) return closed;
        var start = jdbc.query("SELECT period_from FROM year_period_starts WHERE shop_id = ? AND year_number = ?",
                (rs, i) -> SqlDialect.readDate(sqlite, rs, 1), shopId, year)
                .stream().findFirst().orElse(null);
        if (start != null) {
            var end = jdbc.query("SELECT period_to FROM year_period_drafts WHERE shop_id = ? AND year_number = ?",
                    (rs, i) -> SqlDialect.readDate(sqlite, rs, 1), shopId, year)
                    .stream().findFirst().orElse(null);
            if (end == null && ShopContext.MANUFACTURING.equals(shopCode)) {
                end = jdbc.query("SELECT period_to FROM factory_year_counts WHERE year_number = ?",
                        (rs, i) -> SqlDialect.readDate(sqlite, rs, 1), year).stream().findFirst().orElse(null);
            }
            return new Period(year, periodName(shopId, year), start, activeEnd(shopId, year, start), false, true, end != null, end);
        }
        if (ShopContext.MANUFACTURING.equals(shopCode)) {
            var draft = jdbc.query("SELECT period_from, period_to FROM factory_year_counts WHERE year_number = ?",
                    (rs, i) -> {
                        LocalDate pFrom = SqlDialect.readDate(sqlite, rs, 1);
                        LocalDate pTo = SqlDialect.readDate(sqlite, rs, 2);
                        return new Period(year, "Năm " + year, pFrom, activeEnd(shopId, year, pFrom), false, true, true, pTo);
                    }, year)
                    .stream().findFirst().orElse(null);
            if (draft != null) return draft;
        }
        LocalDate priorEnd = latestClose(shopId);
        return upcomingPeriod(year, priorEnd);
    }

    static Period upcomingPeriod(int year, LocalDate priorEnd) {
        LocalDate from = priorEnd == null ? LocalDate.of(year, 1, 1) : priorEnd.plusDays(1);
        return new Period(year, "Năm " + year, from, from.plusYears(1).minusDays(1), false, false, false, null);
    }

    private String periodName(long shopId, int year) {
        return jdbc.query("SELECT period_name FROM year_period_starts WHERE shop_id = ? AND year_number = ?",
                (rs, i) -> rs.getString(1), shopId, year).stream().findFirst().orElse("Năm " + year);
    }

    private static LocalDate activeEnd(LocalDate from) {
        LocalDate today = LocalDate.now();
        if (today.isBefore(from)) return from;
        LocalDate latestAllowed = from.plusDays(400);
        return today.isAfter(latestAllowed) ? latestAllowed : today;
    }

    private LocalDate activeEnd(long shopId, int year, LocalDate from) {
        LocalDate end = activeEnd(from);
        LocalDate next = nextPeriodStart(shopId, year, from);
        return next != null && !end.isBefore(next) ? next.minusDays(1) : end;
    }

    private LocalDate nextPeriodStart(long shopId, int year, LocalDate from) {
        Object start = SqlDialect.bindDate(sqlite, from);
        LocalDate next = jdbc.queryForObject("""
                SELECT MIN(period_from) FROM (
                    SELECT period_from FROM year_period_starts WHERE shop_id = ? AND year_number <> ? AND period_from >= ?
                    UNION ALL
                    SELECT period_from FROM year_end_balances WHERE shop_id = ? AND year_number <> ? AND period_from >= ?
                ) subsequent
                """, (rs, i) -> SqlDialect.readDate(sqlite, rs, 1), shopId, year, start, shopId, year, start);
        if (from.equals(next)) throw invalid("Có nhiều kỳ cùng ngày bắt đầu; cần đối chiếu dữ liệu kỳ");
        return next;
    }

    private LocalDate previousClose(long shopId, LocalDate from) {
        return jdbc.queryForObject("SELECT MAX(period_to) FROM year_end_balances WHERE shop_id = ? AND period_to < ?",
                (rs, i) -> SqlDialect.readDate(sqlite, rs, 1), shopId, SqlDialect.bindDate(sqlite, from));
    }

    private LocalDate latestClose(long shopId) {
        return jdbc.queryForObject("SELECT MAX(period_to) FROM year_end_balances WHERE shop_id = ?",
                (rs, i) -> SqlDialect.readDate(sqlite, rs, 1), shopId);
    }

    @Transactional
    public Period deleteUnusedPeriod(int year, LocalDate expectedStart) {
        long shopId = shops.currentId();
        jdbc.queryForObject(SqlDialect.lock(sqlite, "SELECT id FROM shops WHERE id = ? FOR UPDATE"), Long.class, shopId);
        Period current = period(year);
        if (!current.started() || current.closed() || !current.periodFrom().equals(expectedStart))
            throw invalid("Kỳ đã thay đổi hoặc không thể xóa. Hãy tải lại để kiểm tra.");
        Object fromTs = SqlDialect.bindDateTime(sqlite, current.periodFrom().atStartOfDay());
        Object toTs = SqlDialect.bindDateTime(sqlite, current.periodTo().plusDays(1).atStartOfDay());
        Boolean used = jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM shop_month_periods WHERE shop_id = ? AND period_year = ?)
                    OR EXISTS(SELECT 1 FROM monthly_books WHERE shop_id = ? AND period_year = ?)
                    OR EXISTS(SELECT 1 FROM stock_documents WHERE shop_id = ? AND document_date >= ? AND document_date < ?)
                    OR EXISTS(SELECT 1 FROM financial_transactions WHERE shop_id = ? AND transaction_date >= ? AND transaction_date < ?)
                """, Boolean.class, shopId, year, shopId, year,
                shopId, fromTs, toTs,
                shopId, fromTs, toTs);
        boolean factoryCount = !shops.isDistribution() && Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM factory_year_counts WHERE year_number = ?)", Boolean.class, year));
        if (Boolean.TRUE.equals(used) || factoryCount)
            throw invalid("Kỳ đã mở tháng hoặc có dữ liệu. Chỉ xóa được kỳ chưa sử dụng.");
        jdbc.update("DELETE FROM year_period_drafts WHERE shop_id = ? AND year_number = ?", shopId, year);
        jdbc.update("DELETE FROM year_period_starts WHERE shop_id = ? AND year_number = ?", shopId, year);
        return period(year);
    }

    @Transactional
    public Period saveStart(int year, LocalDate from, String name) {
        if (year < 2000 || year > 2100 || from == null)
            throw invalid("Mã kỳ hoặc ngày bắt đầu không hợp lệ");
        if (name == null || name.isBlank() || name.trim().length() > 100)
            throw invalid("Tên kỳ phải có từ 1 đến 100 ký tự");
        if (from.isAfter(LocalDate.now())) throw invalid("Không thể bắt đầu kỳ ở ngày tương lai");
        long shopId = shops.currentId();
        jdbc.queryForObject(SqlDialect.lock(sqlite, "SELECT id FROM shops WHERE id = ? FOR UPDATE"), Long.class, shopId);
        if (get(year) != null) throw invalid("Năm đã chốt, không thể đổi ngày bắt đầu");
        Boolean conflicts = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM year_period_starts s WHERE s.shop_id = ? AND s.year_number <> ?
                    AND NOT EXISTS (SELECT 1 FROM year_end_balances b WHERE b.shop_id = s.shop_id AND b.year_number = s.year_number))
                    OR EXISTS (SELECT 1 FROM year_end_balances b WHERE b.shop_id = ? AND b.period_to >= ?)
                """, Boolean.class, shopId, year, shopId, SqlDialect.bindDate(sqlite, from));
        if (Boolean.TRUE.equals(conflicts)) throw invalid("Kỳ mới phải bắt đầu sau các kỳ đã chốt và không trùng kỳ đang mở");
        LocalDate latestClose = latestClose(shopId);
        if (latestClose != null && !from.equals(latestClose.plusDays(1))) throw invalid(nextPeriodStartMessage(latestClose));
        Integer closedMonths = jdbc.queryForObject("SELECT COUNT(*) FROM shop_month_periods WHERE shop_id = ? AND period_year = ?",
                Integer.class, shopId, year);
        if (closedMonths != null && closedMonths > 0) throw invalid("Kỳ đã có tháng chốt; không thể đổi mốc bắt đầu");
        var end = jdbc.query("SELECT period_to FROM year_period_drafts WHERE shop_id = ? AND year_number = ?",
                (rs, i) -> SqlDialect.readDate(sqlite, rs, 1), shopId, year).stream().findFirst().orElse(null);
        if (end != null) validateNamedPeriod(year, from, end);
        Object boundFrom = SqlDialect.bindDate(sqlite, from);
        jdbc.update(sqlite ? """
                INSERT INTO year_period_starts (shop_id, year_number, period_from, period_name) VALUES (?, ?, ?, ?)
                ON CONFLICT (shop_id, year_number) DO UPDATE SET period_from = excluded.period_from,
                    period_name = excluded.period_name, updated_at = strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')
                """ : """
                INSERT INTO year_period_starts (shop_id, year_number, period_from, period_name) VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE period_from = VALUES(period_from), period_name = VALUES(period_name), updated_at = NOW(3)
                """, shopId, year, boundFrom, name.trim());
        jdbc.update("UPDATE year_period_drafts SET period_from = ?, updated_at = " + SqlDialect.nowExpr(sqlite) + " WHERE shop_id = ? AND year_number = ?",
                boundFrom, shopId, year);
        if (ShopContext.MANUFACTURING.equals(ShopContext.code()))
            jdbc.update("UPDATE factory_year_counts SET period_from = ? WHERE year_number = ? AND status <> 'CLOSED'", boundFrom, year);
        return period(year);
    }

    @Transactional
    public Period saveDraftPeriod(int year, LocalDate from, LocalDate to) {
        validateNamedPeriod(year, from, to);
        long shopId = shops.currentId();
        jdbc.queryForObject(SqlDialect.lock(sqlite, "SELECT id FROM shops WHERE id = ? FOR UPDATE"), Long.class, shopId);
        if (get(year) != null) throw invalid("Năm đã chốt, không thể đổi ngày kỳ");
        var savedStart = jdbc.query("SELECT period_from FROM year_period_starts WHERE shop_id = ? AND year_number = ?",
                (rs, i) -> SqlDialect.readDate(sqlite, rs, 1), shopId, year).stream().findFirst().orElse(null);
        if (savedStart == null) throw invalid("Hãy lưu ngày bắt đầu trước");
        if (!savedStart.equals(from)) throw invalid("Ngày bắt đầu khác ngày đã lưu");
        LocalDate priorEnd = previousClose(shopId, from);
        LocalDate nextStart = nextPeriodStart(shopId, year, from);
        validatePeriod(from, to, priorEnd, nextStart);
        LocalDate cutoff = to.plusDays(1);
        LocalDate activeEnd = activeEnd(from);
        if (nextStart != null && !activeEnd.isBefore(nextStart)) activeEnd = nextStart.minusDays(1);
        Object cutoffTs = SqlDialect.bindDateTime(sqlite, cutoff.atStartOfDay());
        Object activeEndTs = SqlDialect.bindDateTime(sqlite, activeEnd.plusDays(1).atStartOfDay());
        Boolean cutsActivity = jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM shop_month_periods WHERE shop_id = ? AND period_year = ? AND month_start > ?)
                    OR EXISTS(SELECT 1 FROM stock_documents WHERE shop_id = ? AND document_date >= ? AND document_date < ?)
                    OR EXISTS(SELECT 1 FROM financial_transactions WHERE shop_id = ? AND transaction_date >= ? AND transaction_date < ?)
                """, Boolean.class, shopId, year, SqlDialect.bindDate(sqlite, YearMonth.from(to).atDay(1)),
                shopId, cutoffTs, activeEndTs,
                shopId, cutoffTs, activeEndTs);
        if (Boolean.TRUE.equals(cutsActivity))
            throw invalid("Ngày kết thúc không được bỏ lại tháng đã mở hoặc giao dịch đã ghi trong kỳ.");
        Object boundFrom = SqlDialect.bindDate(sqlite, from);
        Object boundTo = SqlDialect.bindDate(sqlite, to);
        Integer overlap = jdbc.queryForObject("""
                SELECT COUNT(*) FROM year_end_balances
                WHERE shop_id = ? AND year_number <> ? AND period_from <= ? AND period_to >= ?
                """, Integer.class, shopId, year, boundTo, boundFrom);
        if (overlap != null && overlap > 0) throw invalid("Khoảng ngày trùng kỳ đã chốt");
        jdbc.update(sqlite ? """
                INSERT INTO year_period_drafts (shop_id, year_number, period_from, period_to)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (shop_id, year_number) DO UPDATE SET period_from = excluded.period_from,
                    period_to = excluded.period_to, updated_at = strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')
                """ : """
                INSERT INTO year_period_drafts (shop_id, year_number, period_from, period_to)
                VALUES (?, ?, ?, ?)
                ON DUPLICATE KEY UPDATE period_from = VALUES(period_from), period_to = VALUES(period_to), updated_at = NOW(3)
                """, shopId, year, boundFrom, boundTo);
        if (ShopContext.MANUFACTURING.equals(ShopContext.code())) {
            jdbc.update("UPDATE factory_year_counts SET period_from = ?, period_to = ? WHERE year_number = ? AND status <> 'CLOSED'",
                    boundFrom, boundTo, year);
        }
        return period(year);
    }

    public Balance get(int year) {
        return jdbc.query("""
                SELECT year_number, period_from, period_to, inventory_kg, inventory_value, customer_debt, supplier_debt, profit, closed_at
                FROM year_end_balances WHERE shop_id = ? AND year_number = ?
                """, (rs, i) -> new Balance(rs.getInt(1), SqlDialect.readDate(sqlite, rs, 2), SqlDialect.readDate(sqlite, rs, 3),
                rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8),
                SqlDialect.readDateTime(sqlite, rs, 9)), shops.currentId(), year)
                .stream().findFirst().orElse(null);
    }

    @Transactional
    public Balance reopenYear(int year) {
        long shopId = shops.currentId();
        jdbc.queryForObject(SqlDialect.lock(sqlite, "SELECT id FROM shops WHERE id = ? FOR UPDATE"), Long.class, shopId);
        Balance balance = get(year);
        if (balance == null) throw invalid("Kỳ này chưa chốt");
        Boolean successorStarted = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM year_period_starts WHERE shop_id = ? AND year_number <> ? AND period_from > ?)
                """, Boolean.class, shopId, year, SqlDialect.bindDate(sqlite, balance.periodTo()));
        if (Boolean.TRUE.equals(successorStarted)) throw invalid("Kỳ sau đã dùng bản chốt; không thể mở lại kỳ trước");
        Object periodTo = SqlDialect.bindDate(sqlite, balance.periodTo());
        Boolean dependent = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM year_end_balances WHERE shop_id = ? AND period_to > ?)
                    OR EXISTS (SELECT 1 FROM monthly_books WHERE shop_id = ? AND month_start > ?)
                    OR EXISTS (SELECT 1 FROM distribution_period_closings WHERE shop_id = ? AND period_to > ?)
                """, Boolean.class, shopId, periodTo, shopId,
                SqlDialect.bindDate(sqlite, balance.periodTo().withDayOfMonth(1).minusDays(1)), shopId, periodTo);
        if (Boolean.TRUE.equals(dependent)) throw invalid("Đã có bản chốt tháng này hoặc kỳ sau; không thể mở lại kiểm kê năm");
        if (shops.isDistribution()) {
            Boolean laterStock = jdbc.queryForObject("""
                    SELECT EXISTS (SELECT 1 FROM stock_movements m JOIN products p ON p.id = m.product_id
                                   WHERE p.shop_id = ? AND m.movement_at >= ?)
                    """, Boolean.class, shopId, SqlDialect.bindDateTime(sqlite, balance.periodTo().plusDays(1).atStartOfDay()));
            if (Boolean.TRUE.equals(laterStock)) throw invalid("Kho đã phát sinh sau ngày chốt. Không thể dùng số cân hiện tại để sửa kiểm kê kỳ trước");
            jdbc.update("DELETE FROM distribution_period_closings WHERE shop_id = ? AND period_from = ? AND period_to = ?",
                    shopId, SqlDialect.bindDate(sqlite, balance.periodFrom()), periodTo);
        } else {
            jdbc.update("UPDATE factory_year_counts SET status = 'DRAFT', closed_at = NULL, closed_payroll_cost = NULL WHERE year_number = ? AND status = 'CLOSED'", year);
        }
        jdbc.update("DELETE FROM year_end_inventory_categories WHERE shop_id = ? AND year_number = ?", shopId, year);
        jdbc.update("DELETE FROM year_end_balances WHERE shop_id = ? AND year_number = ?", shopId, year);
        return balance;
    }

    @Transactional
    public void save(int year, LocalDate from, LocalDate to, BigDecimal inventoryKg, BigDecimal inventoryValue, BigDecimal profit) {
        jdbc.queryForObject(SqlDialect.lock(sqlite, "SELECT id FROM shops WHERE id = ? FOR UPDATE"), Long.class, shops.currentId());
        Integer existing = jdbc.queryForObject("SELECT COUNT(*) FROM year_end_balances WHERE shop_id = ? AND year_number = ?",
                Integer.class, shops.currentId(), year);
        if (existing != null && existing > 0) throw invalid("Kỳ đã chốt; bản chốt lịch sử được giữ nguyên");
        validatePeriod(from, to, null, null);
        if (to.isAfter(LocalDate.now())) throw invalid("Không thể chốt ngày tương lai");
        Integer drafts = jdbc.queryForObject("""
                SELECT COUNT(*) FROM stock_documents WHERE shop_id = ? AND status = 'DRAFT'
                  AND document_date >= ? AND document_date < ?
                """, Integer.class, shops.currentId(),
                SqlDialect.bindDateTime(sqlite, from.atStartOfDay()),
                SqlDialect.bindDateTime(sqlite, to.plusDays(1).atStartOfDay()));
        if (drafts != null && drafts > 0)
            throw invalid("Còn phiếu nháp trong kỳ; hãy xác nhận hoặc hủy trước khi chốt năm");
        var savedStart = jdbc.query("SELECT period_from FROM year_period_starts WHERE shop_id = ? AND year_number = ?",
                (rs, i) -> SqlDialect.readDate(sqlite, rs, 1), shops.currentId(), year)
                .stream().findFirst().orElse(null);
        if (savedStart == null || !from.equals(savedStart))
            throw invalid("Hãy lưu ngày bắt đầu kỳ trước khi chốt");
        var configured = jdbc.query("SELECT period_from, period_to FROM year_period_drafts WHERE shop_id = ? AND year_number = ?",
                (rs, i) -> new LocalDate[] {SqlDialect.readDate(sqlite, rs, 1), SqlDialect.readDate(sqlite, rs, 2)}, shops.currentId(), year)
                .stream().findFirst().orElse(null);
        if (configured == null || !from.equals(configured[0]) || !to.equals(configured[1]))
            throw invalid("Hãy lưu ngày kết thúc kỳ trước khi chốt");
        Object boundFrom = SqlDialect.bindDate(sqlite, from);
        Object boundTo = SqlDialect.bindDate(sqlite, to);
        Integer overlapping = jdbc.queryForObject("""
                SELECT COUNT(*) FROM year_end_balances
                WHERE shop_id = ? AND year_number <> ? AND period_from <= ? AND period_to >= ?
                """, Integer.class, shops.currentId(), year, boundTo, boundFrom);
        if (overlapping != null && overlapping > 0) throw invalid("Kỳ chốt năm bị trùng với năm đã chốt");
        LocalDate priorEnd = previousClose(shops.currentId(), from);
        LocalDate nextStart = nextPeriodStart(shops.currentId(), year, from);
        validatePeriod(from, to, priorEnd, nextStart);
        Object cutoff = SqlDialect.bindTimestamp(sqlite, to.plusDays(1).atStartOfDay());
        BigDecimal customerDebt = debt("SALE", cutoff);
        BigDecimal supplierDebt = debt("PURCHASE", cutoff);
        jdbc.update(sqlite ? """
                INSERT INTO year_end_balances
                (shop_id, year_number, period_from, period_to, inventory_kg, inventory_value, customer_debt, supplier_debt, profit, closed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00'))
                ON CONFLICT (shop_id, year_number) DO UPDATE SET inventory_kg = excluded.inventory_kg,
                  inventory_value = excluded.inventory_value, customer_debt = excluded.customer_debt,
                  supplier_debt = excluded.supplier_debt, profit = excluded.profit,
                  period_from = excluded.period_from, period_to = excluded.period_to,
                  closed_at = strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00')
                """ : """
                INSERT INTO year_end_balances
                (shop_id, year_number, period_from, period_to, inventory_kg, inventory_value, customer_debt, supplier_debt, profit, closed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(3))
                ON DUPLICATE KEY UPDATE inventory_kg = VALUES(inventory_kg),
                  inventory_value = VALUES(inventory_value), customer_debt = VALUES(customer_debt),
                  supplier_debt = VALUES(supplier_debt), profit = VALUES(profit),
                  period_from = VALUES(period_from), period_to = VALUES(period_to), closed_at = NOW(3)
                """, shops.currentId(), year, boundFrom, boundTo,
                sqlite ? SqlDialect.scaleQty(inventoryKg) : inventoryKg,
                sqlite ? SqlDialect.scaleMoney(inventoryValue) : inventoryValue,
                sqlite ? SqlDialect.scaleMoney(customerDebt) : customerDebt,
                sqlite ? SqlDialect.scaleMoney(supplierDebt) : supplierDebt,
                sqlite ? SqlDialect.scaleMoney(profit) : profit);
        if (shops.isDistribution()) {
            jdbc.update(sqlite ? """
                    INSERT INTO year_end_inventory_categories (shop_id, year_number, category_id, category_name, raw_kg)
                    SELECT ?, ?, c.id, c.name, decimal_sum(m.quantity_delta_base)
                    FROM stock_movements m JOIN products p ON p.id = m.product_id
                    JOIN product_categories c ON c.id = m.category_id
                    WHERE p.shop_id = ? AND m.movement_at < ?
                    GROUP BY c.id, c.name
                    """ : """
                    INSERT INTO year_end_inventory_categories (shop_id, year_number, category_id, category_name, raw_kg)
                    SELECT ?, ?, c.id, c.name, SUM(m.quantity_delta_base)
                    FROM stock_movements m JOIN products p ON p.id = m.product_id
                    JOIN product_categories c ON c.id = m.category_id
                    WHERE p.shop_id = ? AND m.movement_at < ?
                    GROUP BY c.id, c.name
                    """, shops.currentId(), year, shops.currentId(), cutoff);
        } else {
            jdbc.update("""
                    INSERT INTO year_end_inventory_categories (shop_id, year_number, category_id, category_name, raw_kg)
                    SELECT ?, ?, c.id, c.name, r.quantity_kg
                    FROM factory_raw_counts r JOIN product_categories c ON c.id = r.category_id
                    WHERE r.year_number = ? AND c.shop_id = ?
                    """, shops.currentId(), year, year, shops.currentId());
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message, null);
    }

    static void validateNamedPeriod(int year, LocalDate from, LocalDate to) {
        if (year < 2000 || year > 2100) throw invalid("Năm không hợp lệ");
        validatePeriod(from, to, null, null);
    }

    public static String nextPeriodStartMessage(LocalDate priorEnd) {
        var format = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");
        return "Kỳ trước đã chốt ngày " + priorEnd.format(format)
                + ". Kỳ mới phải bắt đầu từ ngày " + priorEnd.plusDays(1).format(format)
                + ". Vui lòng chọn lại ngày bắt đầu.";
    }

    static void validatePeriod(LocalDate from, LocalDate to, LocalDate priorEnd, LocalDate nextStart) {
        if (from == null || to == null || from.isAfter(to) || from.plusDays(400).isBefore(to))
            throw invalid("Khoảng ngày chốt năm phải dài tối đa 400 ngày");
        if (priorEnd != null && !from.equals(priorEnd.plusDays(1)))
            throw invalid(nextPeriodStartMessage(priorEnd));
        if (nextStart != null && !to.plusDays(1).equals(nextStart))
            throw invalid("Ngày chốt phải sát với kỳ năm sau đã chốt");
    }

    private BigDecimal debt(String type, Object cutoff) {
        if (sqlite) {
            String payment = "SALE".equals(type)
                    ? "SELECT decimal_sum(p.amount) FROM sales_payments p WHERE p.document_id = d.id AND p.payment_date < ?"
                    : "SELECT decimal_sum(f.amount) FROM financial_transactions f WHERE f.reference_type = 'STOCK_DOCUMENT' "
                    + "AND f.reference_id = d.id AND f.category = 'PURCHASE_PAYMENT' "
                    + "AND f.status = 'CONFIRMED' AND f.transaction_date < ?";
            return jdbc.queryForObject("""
                    SELECT COALESCE(decimal_sum(decimal_max(decimal_subtract(d.total_amount, COALESCE((
                    """ + payment + """
                    ), '0')), '0')), '0') FROM stock_documents d
                    WHERE d.shop_id = ? AND d.document_type = ? AND d.status = 'CONFIRMED'
                      AND d.is_internal = 0 AND d.document_date < ?
                    """, BigDecimal.class, cutoff, shops.currentId(), type, cutoff);
        }
        String payment = "SALE".equals(type)
                ? "SELECT SUM(p.amount) FROM sales_payments p WHERE p.document_id = d.id AND p.payment_date < ?"
                : "SELECT SUM(f.amount) FROM financial_transactions f WHERE f.reference_type = 'STOCK_DOCUMENT' "
                + "AND f.reference_id = d.id AND f.category = 'PURCHASE_PAYMENT' "
                + "AND f.status = 'CONFIRMED' AND f.transaction_date < ?";
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(GREATEST(d.total_amount - COALESCE((
                """ + payment + """
                ), 0), 0)), 0) FROM stock_documents d
                WHERE d.shop_id = ? AND d.document_type = ? AND d.status = 'CONFIRMED'
                  AND d.is_internal = 0 AND d.document_date < ?
                """, BigDecimal.class, cutoff, shops.currentId(), type, cutoff);
    }
}
