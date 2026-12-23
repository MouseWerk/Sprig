package com.mousewerk.sprig.data

/** Tells once that changes can't be written, mostly because storage is full, until every place that failed works again. */
class SaveWarning {
  private val broken = HashSet<String>()
  val active get() = broken.isNotEmpty()

  /** True when this is the first failure in a row and should be shown. */
  fun failed(place: String): Boolean { val first = broken.isEmpty(); broken += place; return first }
  fun saved(place: String) { broken -= place }
}

/**
 * Keeps what the database had no space for and writes it with the next change
 * or [saveAgain], in the same order. A full storage so never closes the app or
 * undoes what is on screen. Imports, restores and sync run in [strictly]: they
 * tell about failures themselves and must know of them.
 */
class SavingSql(private val db: Sql, private val isStorage: (Throwable) -> Boolean, /** Called with false after a failure, with true when everything kept back is written. */ private val report: (Boolean) -> Unit) : Sql {
  private class Write(val sql: String, val args: Array<out Any?>)
  private object Nothing

  private val waiting = ArrayList<Write>()
  /** The writes of the transaction that is open. */
  private var open: ArrayList<Write>? = null
  private var broken = false
  private val strict = ThreadLocal<Boolean>()

  override fun <T> strictly(body: () -> T): T {
    val before = strict.get()
    strict.set(true)
    try { return body() } finally { strict.set(before) }
  }

  @Synchronized override fun exec(sql: String, vararg args: Any?) {
    val mine = open ?: return transaction { exec(sql, *args) }
    mine += Write(sql, args)
    if (!broken) try { db.exec(sql, *args) } catch (e: Exception) { if (strict.get() == true || !isStorage(e)) throw e; broken = true }
  }

  override fun <T> query(sql: String, vararg args: Any?, map: (Sql.Row) -> T): List<T> = db.query(sql, *args, map = map)

  @Synchronized override fun <T> transaction(body: () -> T): T {
    if (open != null) return body()
    val mine = ArrayList<Write>()
    var result: Any? = Nothing
    open = mine; broken = false
    try {
      db.transaction {
        for (w in waiting) try { db.exec(w.sql, *w.args) } catch (e: Exception) {
          // A single change that no longer fits must not hold up the others
          if (isStorage(e)) { if (strict.get() == true) throw e; broken = true; break }
        }
        result = body()
        if (broken) throw IllegalStateException("not saved")
      }
      if (waiting.isNotEmpty()) { waiting.clear(); report(true) }
    } catch (e: Exception) {
      if (strict.get() == true || result === Nothing || !broken && !isStorage(e)) throw e
      waiting += mine
      report(false)
    } finally { open = null }
    @Suppress("UNCHECKED_CAST")
    return result as T
  }

  /** Tries again to write what is still waiting. */
  @Synchronized override fun saveAgain() { if (waiting.isNotEmpty()) transaction { } }

  /** Everything is being deleted: nothing old may come back. */
  @Synchronized override fun forgetWaiting() { if (waiting.isNotEmpty()) { waiting.clear(); report(true) } }

  override fun close() = db.close()
}
