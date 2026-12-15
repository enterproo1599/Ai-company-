package com.example.data.room

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object AppDatabaseMigrations {
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE providers ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_audit_logs_createdAt` ON `audit_logs` (`createdAt`)")
        }
    }

    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `learning_telemetry_events` (
                    `id` TEXT NOT NULL,
                    `providerId` TEXT NOT NULL,
                    `modelId` TEXT NOT NULL,
                    `taskType` TEXT NOT NULL,
                    `roleClass` TEXT NOT NULL,
                    `latencyMs` INTEGER NOT NULL,
                    `success` INTEGER NOT NULL,
                    `reviewScore` REAL NOT NULL,
                    `costUsd` REAL NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `learned_adaptation_rules` (
                    `id` TEXT NOT NULL,
                    `scopeKey` TEXT NOT NULL,
                    `ruleType` TEXT NOT NULL,
                    `ruleKey` TEXT NOT NULL,
                    `ruleValueJson` TEXT NOT NULL,
                    `observationCount` INTEGER NOT NULL,
                    `confidence` REAL NOT NULL,
                    `enabled` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
        }
    }
}
