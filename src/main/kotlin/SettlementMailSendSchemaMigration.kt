package com.kontenery

import java.sql.DriverManager

/**
 * Ensures settlement_mail_send exists on databases that skip full Exposed
 * auto-migration (API_ENV=PROD or DB_AUTO_MIGRATE=false).
 */
internal fun ensureSettlementMailSendSchemaIfNeeded(apiConfig: ApiConfig) {
    if (System.getenv("DB_SETTLEMENT_MAIL_SEND_SCHEMA_MIGRATE")?.trim()?.lowercase() in setOf("false", "0", "no")) {
        return
    }

    val url = "jdbc:postgresql://${apiConfig.db.host}:${apiConfig.db.port}/${apiConfig.db.name}"
    DriverManager.getConnection(url, apiConfig.db.user, apiConfig.db.password).use { conn ->
        conn.createStatement().use { stmt ->
            stmt.execute(
                """
                CREATE TABLE IF NOT EXISTS settlement_mail_send (
                    client_id BIGINT PRIMARY KEY REFERENCES clients(id) ON DELETE CASCADE,
                    last_sent_at VARCHAR(40) NOT NULL
                )
                """.trimIndent(),
            )
        }
    }
}
