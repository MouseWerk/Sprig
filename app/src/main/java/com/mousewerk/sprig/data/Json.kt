package com.mousewerk.sprig.data

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.contextual
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Dates as ISO 8601 in UTC; reads both forms, writes one. */
class IsoDate(pattern: String) : KSerializer<Instant> {
  private val format = DateTimeFormatter.ofPattern(pattern, java.util.Locale.ROOT).withZone(ZoneOffset.UTC)
  override val descriptor = PrimitiveSerialDescriptor("IsoDate", PrimitiveKind.STRING)
  override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(format.format(value))
  override fun deserialize(decoder: Decoder): Instant = parse(decoder.decodeString())

  companion object {
    fun parse(s: String): Instant = runCatching { Instant.parse(s) }.getOrElse { OffsetDateTime.parse(s).toInstant() }.truncatedTo(ChronoUnit.MILLIS)
    val MILLIS = IsoDate("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'")
    /** What the iOS app's backups read: no fractions. */
    val SECONDS = IsoDate("uuuu-MM-dd'T'HH:mm:ss'Z'")
  }
}

object SprigJson {
  private fun make(date: IsoDate) = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    coerceInputValues = true
    serializersModule = SerializersModule { contextual(date) }
  }

  /** The database and device sync. */
  val standard = make(IsoDate.MILLIS)
  /** Backup files. */
  val backup = make(IsoDate.SECONDS)
}
