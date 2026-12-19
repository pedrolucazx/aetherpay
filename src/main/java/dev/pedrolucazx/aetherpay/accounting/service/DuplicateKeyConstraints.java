package dev.pedrolucazx.aetherpay.accounting.service;

import java.util.Locale;

import org.springframework.dao.DuplicateKeyException;

/** Identifica a constraint UNIQUE que causou {@link DuplicateKeyException} no MySQL 8. */
final class DuplicateKeyConstraints {

	private DuplicateKeyConstraints() {
	}

	static boolean isOn(DuplicateKeyException ex, String table, String constraint) {
		String qualified = "for key '" + (table + "." + constraint).toLowerCase(Locale.ROOT) + "'";
		String bare = "for key '" + constraint.toLowerCase(Locale.ROOT) + "'";
		Throwable current = ex;
		while (current != null) {
			String message = current.getMessage();
			if (message != null) {
				String normalized = message.toLowerCase(Locale.ROOT);
				if (normalized.contains(qualified) || normalized.contains(bare)) {
					return true;
				}
			}
			current = current.getCause();
		}
		return false;
	}
}
