package com.mousewerk.sprig.data

/**
 * The few database calls Sprig needs. On the device they go to Android's
 * SQLite, in unit tests to the same SQLite through JDBC.
 */
interface Sql : AutoCloseable {
  /** Runs a statement that returns nothing. Arguments: String, Long, Int, Double, Boolean or null. */
  fun exec(sql: String, vararg args: Any?)
  fun <T> query(sql: String, vararg args: Any?, map: (Row) -> T): List<T>
  fun <T> transaction(body: () -> T): T
  /** Failures inside are thrown, not kept for later (see [SavingSql]). */
  fun <T> strictly(body: () -> T): T = body()
  fun saveAgain() {}
  fun forgetWaiting() {}
  override fun close()

  interface Row {
    fun string(i: Int): String
    fun stringOrNull(i: Int): String?
    fun long(i: Int): Long
    fun longOrNull(i: Int): Long?
    fun double(i: Int): Double
  }
}

fun Sql.Row.int(i: Int): Int = long(i).toInt()
fun Sql.Row.bool(i: Int): Boolean = long(i) != 0L
fun Sql.count(sql: String, vararg args: Any?): Int = query(sql, *args) { it.int(0) }.firstOrNull() ?: 0

/** Opens a database file read-only (Anki collections). */
fun interface SqlOpener { fun open(path: java.io.File): Sql }
