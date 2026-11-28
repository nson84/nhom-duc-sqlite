package com.aluminum.manager.inventory;

import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.common.ErrorCode;
import com.aluminum.manager.common.SqlDialect;
import com.aluminum.manager.shop.ShopContext;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DocumentSequenceService {

	private static final DateTimeFormatter PERIOD = DateTimeFormatter.ofPattern("yyyyMM");

	private final JdbcTemplate jdbc;
	private final boolean sqlite;

	public DocumentSequenceService(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
		this.sqlite = SqlDialect.isSqlite(jdbc);
	}

	@Transactional
	public String nextCode(String documentType, LocalDate documentDate) {
		return nextCode(documentType, documentDate, ShopContext.code());
	}

	@Transactional
	public String nextCode(String documentType, LocalDate documentDate, String shopCode) {
		String key = DocumentCodes.sequenceKey(documentType, shopCode);
		String periodKey = documentDate.format(PERIOD);
		jdbc.update(sqlite ? """
				INSERT OR IGNORE INTO document_sequences (document_type, period_key, last_number)
				VALUES (?, ?, 0)
				""" : """
				INSERT IGNORE INTO document_sequences (document_type, period_key, last_number)
				VALUES (?, ?, 0)
				""", key, periodKey);
		Integer current = jdbc.queryForObject(SqlDialect.lock(sqlite, """
				SELECT last_number
				FROM document_sequences
				WHERE document_type = ? AND period_key = ?
				FOR UPDATE
				"""), Integer.class, key, periodKey);
		if (current == null) {
			throw new BusinessException(ErrorCode.INTERNAL_ERROR, "Không cấp được số phiếu", null);
		}
		int next = current + 1;
		jdbc.update("""
				UPDATE document_sequences
				SET last_number = ?
				WHERE document_type = ? AND period_key = ?
				""", next, key, periodKey);
		return DocumentCodes.format(documentType, YearMonth.from(documentDate), next, shopCode);
	}
}
