package io.ledgerlens.app.data

import android.content.Context
import io.ledgerlens.app.model.DayHolding
import io.ledgerlens.app.model.DayRecord
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

/** A file of its own: it grows with every day, and a damaged one must not lock the accounts. */
class DayRecordStore(context: Context) {
    private val file = EncryptedFile(context, "day-records.enc")
    fun load(): List<DayRecord> = file.read()?.let(::decode).orEmpty()
    fun save(days: List<DayRecord>) = file.write(encode(days))
    companion object {
        fun encode(days: List<DayRecord>): JSONObject = JSONObject().put("schema", 1).put("days", JSONArray(days.map { d ->
            JSONObject().put("day", d.day).put("at", d.at).put("rate", d.rate?.toPlainString()).apply { if (d.partial) put("partial", true) }
                .put("held", JSONArray(d.holdings.map { h -> JSONObject().put("s", h.symbol).put("q", h.quantity.toPlainString()).put("v", h.value?.stripTrailingZeros()?.toPlainString()) }))
        }))
        fun decode(root: JSONObject): List<DayRecord> {
            require(root.getInt("schema") == 1)
            val rows = root.getJSONArray("days")
            return (0 until rows.length()).map { rows.getJSONObject(it).let { d ->
                val held = d.getJSONArray("held")
                DayRecord(d.getLong("day"), d.getLong("at"), (0 until held.length()).map { i -> held.getJSONObject(i).let { h -> DayHolding(h.getString("s"), BigDecimal(h.getString("q")), if (h.has("v")) BigDecimal(h.getString("v")) else null) } },
                    d.optBoolean("partial"), if (d.has("rate")) BigDecimal(d.getString("rate")) else null)
            } }.sortedBy { it.day }
        }
    }
}
