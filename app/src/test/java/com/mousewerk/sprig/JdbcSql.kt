package com.mousewerk.sprig

import com.mousewerk.sprig.data.FileStore
import com.mousewerk.sprig.data.Prefs
import com.mousewerk.sprig.data.Sql
import com.mousewerk.sprig.data.Store
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.Instant

class JdbcSql(path: String = ":memory:") : Sql {
  private val c = DriverManager.getConnection("jdbc:sqlite:$path")
  private var depth = 0

  private fun prepare(sql: String, args: Array<out Any?>): PreparedStatement = c.prepareStatement(sql).also { s ->
    args.forEachIndexed { i, a -> s.setObject(i + 1, if (a is Boolean) (if (a) 1 else 0) else a) }
  }
  @Synchronized override fun exec(sql: String, vararg args: Any?) { prepare(sql, args).use { it.execute() } }
  @Synchronized override fun <T> query(sql: String, vararg args: Any?, map: (Sql.Row) -> T): List<T> = prepare(sql, args).use { s ->
    s.executeQuery().use { r -> val row = Row(r); buildList { while (r.next()) add(map(row)) } }
  }
  @Synchronized override fun <T> transaction(body: () -> T): T {
    if (depth++ == 0) exec("BEGIN")
    return try { body().also { if (depth == 1) exec("COMMIT") } } catch (e: Throwable) { if (depth == 1) exec("ROLLBACK"); throw e } finally { depth-- }
  }
  override fun close() = c.close()

  private class Row(val r: ResultSet) : Sql.Row {
    override fun string(i: Int): String = r.getString(i + 1) ?: ""
    override fun stringOrNull(i: Int): String? = r.getString(i + 1)
    override fun long(i: Int) = r.getLong(i + 1)
    override fun longOrNull(i: Int): Long? = r.getLong(i + 1).takeIf { !r.wasNull() }
    override fun double(i: Int) = r.getDouble(i + 1)
  }
}

fun tempDir(): File = Files.createTempDirectory("sprig-test").toFile().also { it.deleteOnExit() }
fun resource(name: String): ByteArray = JdbcSql::class.java.getResourceAsStream("/$name")!!.use { it.readBytes() }

/** A store with a clock the test can move. */
class TestStore(val root: File = tempDir()) {
  var now: Instant = Instant.parse("2026-12-23T10:00:00Z")
  val files = FileStore(root)
  val store = Store(JdbcSql(), files, Prefs(Prefs.Memory())) { now }
}
