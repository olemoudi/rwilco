package dev.rwilco.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ReminderEntity::class, FiringEventEntity::class],
    version = RwilcoDatabase.VERSION,
    exportSchema = true,
)
abstract class RwilcoDatabase : RoomDatabase() {

    abstract fun reminders(): ReminderDao

    abstract fun events(): FiringEventDao

    companion object {
        /** A named constant so MigrationChainTest can assert the chain reaches it. */
        const val VERSION = 19
        private const val NAME = "rwilco.db"

        /** One entry per version step; `// vN: what it added` on each. */
        val MIGRATIONS: Array<Migration> = arrayOf(
            // v2: the firing state. Nullable epoch millis, so every reminder written by v1 comes
            // through as "never snoozed, never rang, nothing armed" — which is what it was.
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN snoozedUntil INTEGER")
                    db.execSQL("ALTER TABLE reminder ADD COLUMN lastFiredAt INTEGER")
                    db.execSQL("ALTER TABLE reminder ADD COLUMN armedFor INTEGER")
                }
            },
            // v3: rules that combine. Everything written before this is an ANY reminder with
            // nothing ticked off and no rule behind its armed moment — which is what it was.
            object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN ruleMatch TEXT NOT NULL DEFAULT 'ANY'")
                    db.execSQL("ALTER TABLE reminder ADD COLUMN armedRule INTEGER")
                    db.execSQL("ALTER TABLE reminder ADD COLUMN firedRules TEXT NOT NULL DEFAULT ''")
                }
            },
            // v4: recurrence asked for rather than assumed. Everything written before this
            // rang again whenever its trigger could, so the reminders that keep going are the
            // ones whose trigger IS a recurrence — a repeating time or a random window. A place
            // or a date was one-shot in intent all along, and only behaved otherwise because
            // the app never asked. The discriminators are frozen, so matching the JSON is safe.
            object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN repeats INTEGER NOT NULL DEFAULT 0")
                    db.execSQL(
                        "UPDATE reminder SET repeats = 1 WHERE triggers LIKE '%\"at_time\"%' OR triggers LIKE '%\"random\"%'",
                    )
                }
            },
            // v5: recurrence became a shape rather than a yes/no. Everything that repeated did so
            // by its triggers, which is exactly what "by_trigger" means, so that is what those
            // rows become; the rest keep the "done is done" they already had. The old boolean
            // goes with them — SQLite cannot drop a column here, so the table is rebuilt.
            object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE reminder_v5 (" +
                            "id TEXT NOT NULL PRIMARY KEY, text TEXT NOT NULL, tags TEXT NOT NULL, " +
                            "triggers TEXT NOT NULL, actions TEXT NOT NULL, status TEXT NOT NULL, " +
                            "createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, doneAt INTEGER, " +
                            "snoozedUntil INTEGER, lastFiredAt INTEGER, armedFor INTEGER, " +
                            "ruleMatch TEXT NOT NULL DEFAULT 'ANY', armedRule INTEGER, " +
                            "firedRules TEXT NOT NULL DEFAULT '', " +
                            "recurrence TEXT NOT NULL DEFAULT '" + NO_RECURRENCE + "', lastDealtAt INTEGER)",
                    )
                    db.execSQL(
                        "INSERT INTO reminder_v5 SELECT id, text, tags, triggers, actions, status, " +
                            "createdAt, updatedAt, doneAt, snoozedUntil, lastFiredAt, armedFor, " +
                            "ruleMatch, armedRule, firedRules, " +
                            "CASE repeats WHEN 1 THEN '" + BY_TRIGGER_RECURRENCE + "' ELSE '" + NO_RECURRENCE + "' END, " +
                            "NULL FROM reminder",
                    )
                    db.execSQL("DROP TABLE reminder")
                    db.execSQL("ALTER TABLE reminder_v5 RENAME TO reminder")
                    db.execSQL("CREATE INDEX IF NOT EXISTS index_reminder_status ON reminder (status)")
                }
            },
            // v6: the safety net — whether a firing nobody answers gets one quiet word about it,
            // and when that word was last said. Two columns added, nothing rewritten: off is
            // what every reminder already written meant, since nobody asked for it.
            object : Migration(5, 6) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN safetyNet INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE reminder ADD COLUMN nudgedAt INTEGER")
                }
            },
            // v7: the moment a "hecho" spends when nothing has rung yet. Null everywhere it did
            // not exist, which is what every row already meant: nothing had been dealt with
            // ahead of time, because there was no way to.
            object : Migration(6, 7) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN dealtThrough INTEGER")
                }
            },
            // Which rule the last ring was for. Null on every existing row, which reads as "not
            // known" — a place held to a ring it cannot attribute is read as it always was.
            object : Migration(7, 8) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN lastFiredRule INTEGER")
                }
            },
            // v9: what happened to a reminder, per reminder (FiringEventEntity). A new table
            // and nothing on the old one: every existing row simply has no history yet.
            object : Migration(8, 9) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `firing_event` (" +
                            "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `reminderId` TEXT NOT NULL, `at` INTEGER NOT NULL, " +
                            "`kind` TEXT NOT NULL, `ruleIndex` INTEGER, `detail` TEXT, " +
                            "FOREIGN KEY(`reminderId`) REFERENCES `reminder`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                    )
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_firing_event_reminderId_at` ON `firing_event` (`reminderId`, `at`)")
                }
            },
            // v10: the place a snooze waits at ("cuando llegue a casa"), a trigger's JSON. Null
            // on every existing row, which reads as no such snooze.
            object : Migration(9, 10) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN snoozedToPlace TEXT")
                }
            },
            // v11: the deadline on a set of rules (Deadline, as JSON) and when the round under
            // way runs out. Null on every existing row: no deadline, and nothing running.
            object : Migration(10, 11) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN deadline TEXT")
                    db.execSQL("ALTER TABLE reminder ADD COLUMN expiresAt INTEGER")
                }
            },
            // v12: when a routine was last asked whether it had been done. Null on every
            // existing row: never asked, which is what every row written before routines is.
            object : Migration(11, 12) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN askedAt INTEGER")
                }
            },
            // v13: when a pause was last lifted. Null on every existing row: never paused, so
            // nothing that has already rung is un-silenced by the upgrade itself.
            object : Migration(12, 13) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN resumedAt INTEGER")
                }
            },
            // v14: when the pause now standing began, which is what freezes a routine's count.
            // Null on every existing row — a routine already paused at the upgrade resumes as
            // it always did, its count having run; only pauses from here on are frozen.
            object : Migration(13, 14) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN pausedAt INTEGER")
                }
            },
            // v15: which kind of contact a routine is, which is what makes it one at all.
            // Null on every existing row, and that is the truth about them: nothing written
            // before this existed belongs to anybody, so every routine stays an ordinary one.
            object : Migration(14, 15) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN contactKind TEXT")
                }
            },
            // v16: how close a contact is, and what on it was changed by hand — its cadence, its
            // days, its window. Null (or false) on every existing row is the truth about them: a
            // 0.117.0 contact was never asked how close, and nothing on it was set apart from
            // Settings.
            object : Migration(15, 16) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN contactCloseness TEXT")
                    db.execSQL("ALTER TABLE reminder ADD COLUMN contactCadenceByHand INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE reminder ADD COLUMN contactDays TEXT")
                    db.execSQL("ALTER TABLE reminder ADD COLUMN contactWindow TEXT")
                }
            },
            // v17: a ring put off until the reminder's own rules ring it again ("la próxima vez
            // que llegue a…"). False on every existing row, which reads as no such snooze.
            object : Migration(16, 17) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN snoozedToRules INTEGER NOT NULL DEFAULT 0")
                }
            },
            // v18: «¿Cuándo lo haces?», the moment a routine's owner said they would do it. Null
            // on every existing row, which reads as no plan.
            object : Migration(17, 18) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN plannedAt INTEGER")
                }
            },
            // v19: the day a pause lifts itself. Null on every existing row: a pause that stands
            // until somebody lifts it, which is the only kind there was.
            object : Migration(18, 19) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE reminder ADD COLUMN pausedUntil TEXT")
                }
            },
        )

        /** What "it repeated" meant before v5 had words for anything else. */
        private const val BY_TRIGGER_RECURRENCE = "{\"type\":\"by_trigger\"}"

        @Volatile
        private var instance: RwilcoDatabase? = null

        fun get(context: Context): RwilcoDatabase = instance ?: synchronized(this) {
            instance ?: build(context.applicationContext).also { instance = it }
        }

        private fun build(context: Context): RwilcoDatabase =
            // No destructive fallback of any kind (0.167.0). An upgrade without its migration must
            // fail loudly (and MigrationChainTest fails first); so must a downgrade — an older
            // build installed by hand over a newer one — which used to drop every table. Failing
            // leaves the rows on disk, and the newer build installed again opens them as they were.
            Room.databaseBuilder(context, RwilcoDatabase::class.java, NAME)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
