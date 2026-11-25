package com.kontenery.repository.impl

import com.kontenery.data.Client
import com.kontenery.data.ClientBankAccount
import com.kontenery.data.utils.BankAccount
import com.kontenery.repository.ClientBankAccountRepository
import com.kontenery.repository.entity.ClientBankAccountEntity
import com.kontenery.repository.entity.ClientBankAccountTable
import com.kontenery.repository.entity.ClientEntity
import com.kontenery.repository.entity.suspendTransaction

class ClientBankAccountRepositoryImpl: ClientBankAccountRepository {

    override suspend fun save(dto: ClientBankAccount): ClientBankAccount = suspendTransaction {
        val clientEntity = dto.client?.id?.let { ClientEntity.findById(it) }

        val entity = ClientBankAccountEntity.new {
            client = clientEntity
            bankAccount = dto.bankAccount
            createdAt = dto.createdAt
            ignored = dto.ignored
        }
        entity.toDomain()
    }

    override suspend fun get(id: Long): ClientBankAccount? = suspendTransaction {
        ClientBankAccountEntity.findById(id)?.toDomain()
    }

    override suspend fun getAllForClient(clientId: Long): List<ClientBankAccount> = suspendTransaction {
        ClientBankAccountEntity
            .find { ClientBankAccountTable.client eq clientId }
            .map { it.toDomain() }
    }

    override suspend fun findClientByAccountNumber(accountNumber: String): Client? = suspendTransaction {
        val variants = BankAccount.lookupVariants(accountNumber)
        if (variants.isEmpty()) return@suspendTransaction null

        ClientBankAccountEntity
            .find { ClientBankAccountTable.bankAccount inList variants }
            .firstOrNull { !it.ignored }
            ?.client
            ?.toClient()
    }

    override suspend fun findBankAccountByAccountNumber(accountNumber: String): ClientBankAccount?  = suspendTransaction {
        val variants = BankAccount.lookupVariants(accountNumber)
        if (variants.isEmpty()) return@suspendTransaction null

        ClientBankAccountEntity
            .find { ClientBankAccountTable.bankAccount inList variants }
            .firstOrNull()
            ?.toDomain()
    }

    override suspend fun listIgnored(): List<ClientBankAccount> = suspendTransaction {
        ClientBankAccountEntity
            .find { ClientBankAccountTable.ignored eq true }
            .map { it.toDomain() }
    }

    override suspend fun update(id: Long, updated: ClientBankAccount): ClientBankAccount? = suspendTransaction {
        val entity = ClientBankAccountEntity.findById(id) ?: return@suspendTransaction null
        entity.client = updated.client?.id?.let { ClientEntity.findById(it) }
        entity.bankAccount = updated.bankAccount
        entity.createdAt = updated.createdAt
        entity.ignored = updated.ignored
        entity.toDomain()
    }

    override suspend fun delete(id: Long): Boolean = suspendTransaction {
        ClientBankAccountEntity.findById(id)?.let {
            it.delete()
            true
        } ?: false
    }

}