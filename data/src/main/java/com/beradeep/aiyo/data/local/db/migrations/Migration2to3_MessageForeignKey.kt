package com.beradeep.aiyo.data.local.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class Migration2to3_MessageForeignKey : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE `messages_new` (
                `id` BLOB NOT NULL,
                `conversationId` BLOB NOT NULL,
                `role` TEXT NOT NULL,
                `content` TEXT NOT NULL,
                `timestamp` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`conversationId`) REFERENCES `conversations`(`id`) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        // Previous versions could leave messages without a conversation.
        db.execSQL(
            """
            INSERT INTO `messages_new` (`id`, `conversationId`, `role`, `content`, `timestamp`)
            SELECT m.`id`, m.`conversationId`, m.`role`, m.`content`, m.`timestamp`
            FROM `messages` AS m
            INNER JOIN `conversations` AS c ON c.`id` = m.`conversationId`
            """.trimIndent()
        )
        db.execSQL("DROP TABLE `messages`")
        db.execSQL("ALTER TABLE `messages_new` RENAME TO `messages`")
        db.execSQL("CREATE INDEX `index_messages_conversationId` ON `messages` (`conversationId`)")
    }
}
