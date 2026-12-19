package dev.pedrolucazx.aetherpay.accounting.domain;

import java.util.regex.Pattern;

/** Conta do plano de contas. Criada por {@link #open} com validação; restaurada do banco pelo construtor. */
public record Account(
		Long id,
		String externalId,
		String ownerExternalId,
		AccountKind kind,
		SystemCode systemCode,
		AccountStatus status,
		Integer statementClosingDay,
		Integer statementDueDay) {

	private static final Pattern EXTERNAL_ID = Pattern.compile("[A-Za-z0-9._:-]{1,64}");
	private static final int MAX_OWNER_ID = 64;

	public static Account open(String externalId, String ownerExternalId, AccountKind kind,
			Long creditLimitCents, Integer statementClosingDay, Integer statementDueDay) {
		if (kind == null || kind == AccountKind.SYSTEM) {
			throw invalid("Conta SYSTEM não pode ser criada por esta rota.");
		}
		requireValidExternalId(externalId);
		if (ownerExternalId == null || ownerExternalId.isBlank() || ownerExternalId.length() > MAX_OWNER_ID) {
			throw invalid("ownerExternalId deve ter 1 a 64 caracteres.");
		}
		if (kind == AccountKind.CREDIT_CARD) {
			if (creditLimitCents == null || creditLimitCents < 0) {
				throw invalid("Limite do cartão deve ser informado e não negativo.");
			}
			if (!validDay(statementClosingDay) || !validDay(statementDueDay)) {
				throw invalid("Dias de fechamento e vencimento devem estar entre 1 e 28.");
			}
		} else if (creditLimitCents != null || statementClosingDay != null || statementDueDay != null) {
			throw invalid("Campos de cartão só são aceitos em CREDIT_CARD.");
		}
		return new Account(null, externalId, ownerExternalId, kind, null, AccountStatus.ACTIVE,
				statementClosingDay, statementDueDay);
	}

	/** Única validação de externalId (abertura e consultas): regex do padrão, sem "." nem "..". */
	public static String requireValidExternalId(String externalId) {
		if (externalId == null || !EXTERNAL_ID.matcher(externalId).matches()
				|| externalId.equals(".") || externalId.equals("..")) {
			throw invalid("externalId fora do padrão [A-Za-z0-9._:-]{1,64} (\".\" e \"..\" são proibidos).");
		}
		return externalId;
	}

	private static boolean validDay(Integer day) {
		return day != null && day >= 1 && day <= 28;
	}

	private static AccountingException invalid(String message) {
		return new AccountingException(ErrorCode.VALIDATION_ERROR, message);
	}
}
