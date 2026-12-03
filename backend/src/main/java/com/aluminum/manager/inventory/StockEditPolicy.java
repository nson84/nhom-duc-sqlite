package com.aluminum.manager.inventory;

import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.common.ErrorCode;
import java.time.LocalDateTime;

final class StockEditPolicy {
	private StockEditPolicy() {
	}

	static void requireValidConfirmation(LocalDateTime confirmedAt, LocalDateTime now) {
		if (confirmedAt == null || now.isBefore(confirmedAt)) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Thời điểm xác nhận phiếu không hợp lệ", null);
		}
	}
}
