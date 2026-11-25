package com.kontenery

import java.sql.DriverManager

/**
 * Ensures client_bank_account.ignored exists on databases that skip full Exposed
 * auto-migration (API_ENV=PROD or DB_AUTO_MIGRATE=false).
 * Disable with DB_BANK_ACCOUNT_IGNORED_SCHEMA_MIGRATE=false.
 */
internal fun ensureBankAccountIgnoredSchemaIfNeeded(apiConfig: ApiConfig) {
    if (System.getenv("DB_BANK_ACCOUNT_IGNORED_SCHEMA_MIGRATE")?.trim()?.lowercase() in setOf("false", "0", "no")) {
        return
    }

    val url = "jdbc:postgresql://${apiConfig.db.host}:${apiConfig.db.port}/${apiConfig.db.name}"
    DriverManager.getConnection(url, apiConfig.db.user, apiConfig.db.password).use { conn ->
        conn.createStatement().use { stmt ->
            stmt.execute(
                """
                ALTER TABLE client_bank_account ADD COLUMN IF NOT EXISTS ignored BOOLEAN NOT NULL DEFAULT false
                """.trimIndent(),
            )
        }
    }
}
