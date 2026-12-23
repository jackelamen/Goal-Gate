package com.goalgate.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/*
 * DAO = "data access object". Each interface lists the database operations
 * for one table. Room writes the real code for us at build time.
 *
 * Functions that return a Flow keep sending new results whenever the table changes,
 * so the screens update by themselves.
 *
 * "suspend" functions are called from coroutines. The plain (non-suspend) ones
 * block until the database is done, so they must only be called from a
 * background thread. The pause screen uses GoalGateApp.dbThread for that.
 */

@Dao
interface SelectedAppDao {
    @Query("SELECT * FROM selected_apps")
    fun observeAll(): Flow<List<SelectedApp>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(app: SelectedApp)

    @Delete
    suspend fun delete(app: SelectedApp)
}

@Dao
interface GoalDao {
    /** Every goal, achieved ones included. Updates by itself. */
    @Query("SELECT * FROM goals ORDER BY position, id")
    fun observeAll(): Flow<List<Goal>>

    /** Every goal, for background work (the pause screen, the widget). */
    @Query("SELECT * FROM goals ORDER BY position, id")
    fun getAll(): List<Goal>

    @Insert
    suspend fun insert(goal: Goal): Long

    @Update
    suspend fun update(goals: List<Goal>)

    @Delete
    suspend fun delete(goal: Goal)
}

@Dao
interface GoalStepDao {
    /** Every step of every goal, in order. Updates by itself. */
    @Query("SELECT * FROM goal_steps ORDER BY goalId, position, id")
    fun observeAll(): Flow<List<GoalStep>>

    /** Every step, for background work (the pause screen, the widget). */
    @Query("SELECT * FROM goal_steps ORDER BY goalId, position, id")
    fun getAll(): List<GoalStep>

    @Update
    suspend fun update(step: GoalStep)

    @Insert
    suspend fun insertAll(steps: List<GoalStep>)

    @Query("DELETE FROM goal_steps WHERE goalId = :goalId")
    suspend fun deleteForGoal(goalId: Long)

    /** Saves the edited step list of one goal: the old list is replaced as a whole. */
    @Transaction
    suspend fun replaceForGoal(goalId: Long, steps: List<GoalStep>) {
        deleteForGoal(goalId)
        insertAll(steps.mapIndexed { index, step -> step.copy(id = 0, goalId = goalId, position = index) })
    }
}

@Dao
interface TriggerLogDao {
    /** Newest first. */
    @Query("SELECT * FROM trigger_logs ORDER BY openedAt DESC")
    fun observeAll(): Flow<List<TriggerLog>>

    /** Returns the id of the new row, so we can update it later. */
    @Insert
    fun insert(log: TriggerLog): Long

    @Update
    fun update(log: TriggerLog)

    /** Every row, for background work such as the widget. */
    @Query("SELECT * FROM trigger_logs")
    fun getAll(): List<TriggerLog>

    /**
     * When the user went on into [packageName] (Continue on an "app opened"
     * pause) since [since], one entry per row. Pauses that were closed, left
     * or never answered do not count: the longer wait before Continue is for
     * going in again and again, not for stopping. See
     * [com.goalgate.app.data.opensThisHour] for how these are counted.
     */
    @Query("SELECT openedAt FROM trigger_logs WHERE packageName = :packageName AND reason = 'OPEN' AND action = 'CONTINUE' AND openedAt >= :since")
    fun openTimesSince(packageName: String, since: Long): List<Long>

    /**
     * The row already written for this exact open, if any. The pause screen can be
     * created twice for one open (the phone is rotated, or Android rebuilds the
     * screen), and it must not log the same open twice.
     */
    @Query("SELECT * FROM trigger_logs WHERE packageName = :packageName AND openedAt = :openedAt AND reason = :reason LIMIT 1")
    fun findTrigger(packageName: String, openedAt: Long, reason: String): TriggerLog?

    /** The reflection lines shown most recently, newest first, so they are not repeated soon. */
    @Query("SELECT questionId FROM trigger_logs WHERE questionId != '' ORDER BY openedAt DESC LIMIT :limit")
    fun recentLineIds(limit: Int): List<String>

    /**
     * When the user started a break ("Take a break" then Continue) since [since].
     * A break only counts once the user goes on with it: choosing one and then
     * tapping Close does not use it up.
     */
    @Query("SELECT openedAt FROM trigger_logs WHERE answer = 'BREAK' AND action = 'CONTINUE' AND openedAt >= :since")
    fun breakTimesSince(since: Long): List<Long>

    @Query("DELETE FROM trigger_logs")
    suspend fun deleteAll()
}

/** The database itself: a list of tables and a way to reach each DAO. */
@Database(
    entities = [SelectedApp::class, TriggerLog::class, Goal::class, GoalStep::class],
    version = 5,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun selectedAppDao(): SelectedAppDao
    abstract fun triggerLogDao(): TriggerLogDao
    abstract fun goalDao(): GoalDao
    abstract fun goalStepDao(): GoalStepDao

    companion object {
        const val FILE_NAME = "goalgate.db"

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, FILE_NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()

        /**
         * Version 2 added the "reason" column to the trigger log.
         * A migration keeps the user's existing data when they update the app.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE trigger_logs ADD COLUMN reason TEXT NOT NULL DEFAULT 'OPEN'")
            }
        }

        /**
         * Version 3 (GoalGate): the goals table, and two new log columns for the
         * goal picked and the answer given. Existing log rows keep everything they
         * had; the new columns start empty (null). The question-progress table from
         * WordGate is no longer used, so it is removed.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS goals (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "text TEXT NOT NULL, " +
                        "why TEXT, " +
                        "position INTEGER NOT NULL, " +
                        "createdAt INTEGER NOT NULL, " +
                        "achievedAt INTEGER)"
                )
                db.execSQL("ALTER TABLE trigger_logs ADD COLUMN goalId INTEGER")
                db.execSQL("ALTER TABLE trigger_logs ADD COLUMN answer TEXT")
                db.execSQL("DROP TABLE IF EXISTS question_progress")
            }
        }

        /**
         * Version 4: when each goal applies (existing goals become "always"),
         * the optional steps inside goals, and the length of a chosen downtime.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE goals ADD COLUMN schedule TEXT NOT NULL DEFAULT 'ALWAYS'")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS goal_steps (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "goalId INTEGER NOT NULL, " +
                        "text TEXT NOT NULL, " +
                        "position INTEGER NOT NULL, " +
                        "doneAt INTEGER)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_goal_steps_goalId ON goal_steps (goalId)")
                db.execSQL("ALTER TABLE trigger_logs ADD COLUMN downtimeMinutes INTEGER")
            }
        }

        /** Version 5: how long the user chose to open the app for. Older rows stay empty (null). */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE trigger_logs ADD COLUMN passMinutes INTEGER")
            }
        }
    }
}
