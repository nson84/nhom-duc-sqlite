package com.aluminum.manager.inventory;

import com.aluminum.manager.common.BusinessException;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StockEditPolicyTest {
	private final LocalDateTime confirmed = LocalDateTime.of(2026, 11, 13, 10, 30);

	@Test
	void acceptsOlderConfirmedDocuments() {
		assertDoesNotThrow(() -> StockEditPolicy.requireValidConfirmation(confirmed, confirmed.plusMonths(6)));
	}

	@Test
	void rejectsInvalidTimestamps() {
		assertDoesNotThrow(() -> StockEditPolicy.requireValidConfirmation(confirmed, confirmed.plusHours(25)));
		assertThrows(BusinessException.class,
				() -> StockEditPolicy.requireValidConfirmation(confirmed, confirmed.minusSeconds(1)));
		assertThrows(BusinessException.class,
				() -> StockEditPolicy.requireValidConfirmation(null, confirmed));
	}
}
