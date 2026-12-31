package com.mousewerk.sprig.desktop

import com.mousewerk.sprig.data.Sql
import com.mousewerk.sprig.data.SqlOpener
import org.sqlite.SQLiteConfig
import org.sqlite.SQLiteException
import java.io.File
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet

/** SQLite through JDBC behind the [Sql] calls. One connection, one caller at a time. */
class DesktopSql private constructor(private val c: Connection) : Sql {
  private var depth = 0

  private fun prepare(sql: String, args: Array<out Any?>): PreparedStatement = c.prepareStatement(sql).also { s ->
    args.forEachIndexed { i, a -> s.setObject(i + 1, if (a is Boolean) (if (a) 1 else 0) else a) }
  }

  @Synchronized override fun exec(sql: String, vararg args: Any?) { prepare(sql, args).use { it.execute() } }

  @Synchronized override fun <T> query(sql: String, vararg args: Any?, map: (Sql.Row) -> T): List<T> = prepare(sql, args).use { s ->
    s.executeQuery().use { r -> val row = ResultRow(r); buildList { while (r.next()) add(map(row)) } }
  }

  @Synchronized override fun <T> transaction(body: () -> T): T {
    if (depth++ == 0) try { exec("BEGIN IMMEDIATE") } catch (e: Throwable) { depth--; throw e }
    try {
      val r = body()
      if (depth == 1) exec("COMMIT")
      return r
    } catch (e: Throwable) {
      // A full disk may have rolled back already
      if (depth == 1) runCatching { exec("ROLLBACK") }
      throw e
    } finally { depth-- }
  }

  @Synchronized override fun close() = c.close()

  private class ResultRow(val r: ResultSet) : Sql.Row {
    override fun string(i: Int): String = r.getString(i + 1) ?: ""
    override fun stringOrNull(i: Int): String? = r.getString(i + 1)
    override fun long(i: Int) = r.getLong(i + 1)
    override fun longOrNull(i: Int): Long? = r.getLong(i + 1).takeIf { !r.wasNull() }
    override fun double(i: Int) = r.getDouble(i + 1)
  }

  companion object {
    private fun connect(file: File, readOnly: Boolean): DesktopSql {
      val config = SQLiteConfig().apply {
        setBusyTimeout(5000)
        if (readOnly) setReadOnly(true) else setJournalMode(SQLiteConfig.JournalMode.WAL)
      }
      return DesktopSql(config.createConnection("jdbc:sqlite:${file.path}"))
    }

    /** Sprig's own database. A damaged file is set aside, never thrown away. */
    fun open(file: File): DesktopSql {
      file.parentFile?.mkdirs()
      fun checked(): DesktopSql {
        val db = connect(file, false)
        try { db.query("SELECT COUNT(*) FROM sqlite_master") { it.long(0) } } catch (e: Throwable) { runCatching { db.close() }; throw e }
        return db
      }
      return try { checked() } catch (e: SQLiteException) {
        if (!code(e).let { it.startsWith("SQLITE_NOTADB") || it.startsWith("SQLITE_CORRUPT") }) throw e
        val at = System.currentTimeMillis()
        for (end in listOf("", "-wal", "-shm")) File(file.path + end).let { if (it.exists()) it.renameTo(File("${file.path}.damaged-$at$end")) }
        checked()
      }
    }

    private fun code(e: SQLiteException) = e.resultCode?.name.orEmpty()

    /** No space left, or the storage itself fails: nothing the app did wrong. */
    fun isStorage(e: Throwable) = e is SQLiteException && listOf("SQLITE_FULL", "SQLITE_IOERR", "SQLITE_CANTOPEN", "SQLITE_READONLY").any { code(e).startsWith(it) }

    /** Someone else's database (an Anki collection), only to read. */
    val reader = SqlOpener { connect(it, true) }
  }
}
