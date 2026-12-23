package com.mousewerk.sprig.data

import android.database.Cursor
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteCantOpenDatabaseException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDiskIOException
import android.database.sqlite.SQLiteFullException
import android.database.sqlite.SQLiteProgram
import android.database.sqlite.SQLiteReadOnlyDatabaseException
import java.io.File

/** Android's SQLite behind the [Sql] calls. */
class AndroidSql private constructor(private val db: SQLiteDatabase) : Sql {
  override fun exec(sql: String, vararg args: Any?) = db.compileStatement(sql).use { bind(it, args); it.execute() }

  override fun <T> query(sql: String, vararg args: Any?, map: (Sql.Row) -> T): List<T> {
    // Typed binding: rawQuery would pass every argument as text
    val cursor = db.rawQueryWithFactory({ _, driver, table, query -> bind(query, args); SQLiteCursor(driver, table, query) }, sql, null, "")
    return cursor.use { c -> val row = CursorRow(c); buildList { while (c.moveToNext()) add(map(row)) } }
  }

  override fun <T> transaction(body: () -> T): T {
    db.beginTransaction()
    try { val r = body(); db.setTransactionSuccessful(); return r } finally { db.endTransaction() }
  }

  override fun close() = db.close()

  private fun bind(p: SQLiteProgram, args: Array<out Any?>) = args.forEachIndexed { i, a ->
    when (a) {
      null -> p.bindNull(i + 1)
      is String -> p.bindString(i + 1, a)
      is Boolean -> p.bindLong(i + 1, if (a) 1 else 0)
      is Double -> p.bindDouble(i + 1, a)
      is Float -> p.bindDouble(i + 1, a.toDouble())
      is Number -> p.bindLong(i + 1, a.toLong())
      else -> throw IllegalArgumentException("Can't bind ${a::class}")
    }
  }

  private class CursorRow(val c: Cursor) : Sql.Row {
    override fun string(i: Int): String = c.getString(i) ?: ""
    override fun stringOrNull(i: Int): String? = c.getString(i)
    override fun long(i: Int) = c.getLong(i)
    override fun longOrNull(i: Int): Long? = if (c.isNull(i)) null else c.getLong(i)
    override fun double(i: Int) = c.getDouble(i)
  }

  companion object {
    /** Sprig's own database. A damaged file is set aside, never thrown away. */
    fun open(file: File): AndroidSql {
      file.parentFile?.mkdirs()
      val aside = DatabaseErrorHandler { db ->
        runCatching { db.close() }
        for (end in listOf("", "-wal", "-shm")) File(file.path + end).let { if (it.exists()) it.renameTo(File("${file.path}.damaged-${System.currentTimeMillis()}$end")) }
      }
      return AndroidSql(SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING, aside))
    }

    /** No space left, or the storage itself fails: nothing the app did wrong. */
    fun isStorage(e: Throwable) = e is SQLiteFullException || e is SQLiteDiskIOException || e is SQLiteCantOpenDatabaseException || e is SQLiteReadOnlyDatabaseException

    /** Someone else's database (an Anki collection), only to read. */
    val reader = SqlOpener { file -> AndroidSql(SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS) { }) }
  }
}
