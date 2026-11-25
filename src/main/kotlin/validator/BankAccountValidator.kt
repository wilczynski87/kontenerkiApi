package com.kontenery.validator

import com.kontenery.data.ClientBankAccount
import com.kontenery.data.utils.BankAccount
import com.kontenery.data.utils.errors.BankAccountError
import com.kontenery.data.utils.errors.ValidationErrorType
import com.kontenery.service.BankAccountService

class BankAccountValidator(
    private val bankAccountService: BankAccountService,
    private val blockedBankAccounts: Set<String> = emptySet(),
) {
    suspend fun validate(bankAccount: ClientBankAccount): BankAccountError? {
        val accountNumber = bankAccount.bankAccount
            ?: return BankAccountError(
                title = ValidationErrorType.NOT_FOUND.name,
                message = "Bank account number is required"
            )

        if (accountNumber.isBlank()) {
            return BankAccountError(
                title = ValidationErrorType.NOT_FOUND.name,
                message = "Bank account number cannot be blank",
                bankAccount = accountNumber
            )
        }

        if (bankAccount.ignored) {
            if (bankAccount.client?.id != null) {
                return BankAccountError(
                    title = ValidationErrorType.BLOCKED.name,
                    message = "Ignored bank account cannot be linked to a client",
                    bankAccount = accountNumber,
                )
            }
            val existingIgnored = bankAccountService.findBankAccountByAccountNumber(accountNumber)
            if (existingIgnored != null && existingIgnored.id != bankAccount.id) {
                val message = if (existingIgnored.client?.id != null) {
                    "Bank account $accountNumber is assigned to a client and cannot be ignored"
                } else {
                    "Bank account $accountNumber already exists"
                }
                return BankAccountError(
                    title = ValidationErrorType.DUPLICATED.name,
                    message = message,
                    bankAccount = accountNumber,
                    existingId = existingIgnored.id,
                )
            }
            return null
        }

        // Some bank accounts (e.g. cash-in / bank deposit clearing) are used by clients,
        // but are not real "client bank accounts" and must not be assignable.
        val variants = BankAccount.lookupVariants(accountNumber)
        if (variants.any { it in blockedBankAccounts }) {
            return BankAccountError(
                title = ValidationErrorType.BLOCKED.name,
                message = "Bank account $accountNumber is blocked and cannot be assigned to a client",
                bankAccount = accountNumber,
            )
        }

        val existing = bankAccountService.findBankAccountByAccountNumber(accountNumber)
        if (existing != null && existing.id != bankAccount.id) {
            if (existing.ignored && bankAccount.client?.id != null) {
                return null
            }
            return BankAccountError(
                title = ValidationErrorType.DUPLICATED.name,
                message = "Bank account $accountNumber already exists",
                bankAccount = accountNumber,
                existingId = existing.id
            )
        }

        return null
    }
}
