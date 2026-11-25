package com.kontenery.repository.entity

import com.kontenery.data.Client
import com.kontenery.data.ClientBankAccount
import com.kontenery.data.ClientCompanyData
import com.kontenery.data.ClientPersonalData
import org.jetbrains.exposed.dao.LongEntity
import org.jetbrains.exposed.dao.LongEntityClass
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.dao.id.LongIdTable
import org.jetbrains.exposed.sql.ReferenceOption
import org.jetbrains.exposed.sql.kotlin.datetime.*

object ClientPersonalDataTable : LongIdTable("client_personal_data") {
    val firstName = text("first_name").nullable()
    val lastName = text("last_name").nullable()
    val pesel = text("pesel").nullable()
    val passport = text("passport").nullable()
    val addressId = optReference("address_id", AddressTable, onDelete = ReferenceOption.SET_NULL)
    val phone = text("phone").nullable()
    val email = text("email").nullable()
    val salutation = text("salutation").nullable()
}

object ClientCompanyDataTable : LongIdTable("client_company_data") {
    val name = text("name").nullable()
    val nip = text("nip").nullable()
    val krs = text("krs").nullable()
    val addressId = optReference("address_id", AddressTable, onDelete = ReferenceOption.SET_NULL)
    val phone = text("phone").nullable()
    val email = text("email").nullable()
    val needInvoice = bool("need_invoice").nullable()
}

object ClientTable : LongIdTable("clients") {
    val personalDataId = optReference("personal_data_id", ClientPersonalDataTable, onDelete = ReferenceOption.SET_NULL)
    val companyDataId = optReference("company_data_id", ClientCompanyDataTable, onDelete = ReferenceOption.SET_NULL)
    val password = text("password").nullable()
    val googleSub = text("google_sub").nullable()
    val isActive = bool("is_active").nullable()
    val createdAt = date("created_at").nullable()
    val updatedAt = date("updated_at").nullable()
    val invoiceTitle = text("invoice_title").nullable()
}

object ClientBankAccountTable : LongIdTable("client_bank_account") {
    val client = optReference("client_id", ClientTable)
    val bankAccount = text("bank_account").nullable()
    val createdAt = date("created_at").nullable()
    val ignored = bool("ignored").default(false)
}

class ClientPersonalDataEntity(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<ClientPersonalDataEntity>(ClientPersonalDataTable)

    var firstName by ClientPersonalDataTable.firstName
    var lastName by ClientPersonalDataTable.lastName
    var pesel by ClientPersonalDataTable.pesel
    var passport by ClientPersonalDataTable.passport
    var address by AddressEntity optionalReferencedOn ClientPersonalDataTable.addressId
    var phone by ClientPersonalDataTable.phone
    var email by ClientPersonalDataTable.email
    var salutation by ClientPersonalDataTable.salutation

    fun toClientPersonalData() = ClientPersonalData(
        id = id.value,
        firstName = firstName,
        lastName = lastName,
        pesel = pesel,
        passport = passport,
        address = address?.toAddress(),
        phone = phone,
        email = email,
        salutation = salutation ?: "Drogi Kliencie"
    )
}

class ClientCompanyDataEntity(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<ClientCompanyDataEntity>(ClientCompanyDataTable)

    var name by ClientCompanyDataTable.name
    var nip by ClientCompanyDataTable.nip
    var krs by ClientCompanyDataTable.krs
    var address by AddressEntity optionalReferencedOn ClientCompanyDataTable.addressId
    var phone by ClientCompanyDataTable.phone
    var email by ClientCompanyDataTable.email
    var needInvoice by ClientCompanyDataTable.needInvoice

    fun toClientCompanyData() = ClientCompanyData(
        id = id.value,
        name = name,
        nip = nip,
        krs = krs,
        address = address?.toAddress(),
        phone = phone,
        email = email,
        needInvoice = needInvoice
    )
}

class ClientEntity(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<ClientEntity>(ClientTable)

    var personalData by ClientPersonalDataEntity optionalReferencedOn ClientTable.personalDataId
    var companyData by ClientCompanyDataEntity optionalReferencedOn ClientTable.companyDataId
    var password by ClientTable.password
    var googleSub by ClientTable.googleSub
    var isActive by ClientTable.isActive
    var createdAt by ClientTable.createdAt
    var updatedAt by ClientTable.updatedAt
    var invoiceTitle by ClientTable.invoiceTitle
    val bankAccounts by ClientBankAccountEntity optionalReferrersOn ClientBankAccountTable.client

    fun toClient() = Client(
            id = id.value,
            clientPrivate = personalData?.toClientPersonalData(),
            clientCompany = companyData?.toClientCompanyData(),
            password = password,
            isActive = isActive,
            createdAt = createdAt,
            updatedAt = updatedAt,
            invoiceTitle = invoiceTitle,
            bankAccounts = bankAccounts.mapNotNull { it.bankAccount }
        )
    fun getEmail(): String? = emails().firstOrNull()

    fun emails(): Set<String> = buildSet {
        personalData?.email.normalizeEmail()?.let { add(it) }
        companyData?.email.normalizeEmail()?.let { add(it) }
    }

    fun hasEmail(normalizedEmail: String): Boolean = normalizedEmail in emails()

    fun normalizedPesel(): String? = personalData?.pesel?.trim()?.takeUnless { it.isBlank() }

    fun resolvePassword(): String? = password?.trim()?.takeUnless { it.isBlank() }
        ?: personalData?.pesel?.trim()?.takeUnless { it.isBlank() }
        ?: companyData?.nip?.trim()?.takeUnless { it.isBlank() }
}

internal fun String?.normalizeEmail(): String? =
    this?.trim()?.takeUnless { it.isBlank() }?.lowercase()

class ClientBankAccountEntity(id: EntityID<Long>) : LongEntity(id) {
    companion object : LongEntityClass<ClientBankAccountEntity>(ClientBankAccountTable)

    var client by ClientEntity optionalReferencedOn ClientBankAccountTable.client
    var bankAccount by ClientBankAccountTable.bankAccount
    var createdAt by ClientBankAccountTable.createdAt
    var ignored by ClientBankAccountTable.ignored

    fun toDomain() = ClientBankAccount(
        id = id.value,
        client = client?.toClient(),
        bankAccount = bankAccount,
        createdAt = createdAt,
        ignored = ignored,
    )
}