package io.ledgerlens.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import io.ledgerlens.app.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.BigDecimal
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One file, AES-GCM with a key that never leaves the Android Keystore. */
internal class EncryptedFile(context: Context, name: String) {
    private val file = AtomicFile(File(context.filesDir, name))
    // Two files share the key. Made twice, the second one would lock out whatever the first had written.
    private fun key(): SecretKey = synchronized(keyLock) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()); generateKey()
        }
    }
    /** Null when nothing was saved yet. */
    @Synchronized fun read(): JSONObject? {
        if (!file.baseFile.exists()) return null
        val raw = file.readFully(); require(raw.size > 13)
        val size = raw[0].toInt() and 255; require(size == 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(1, size + 1)))
        return JSONObject(cipher.doFinal(raw.copyOfRange(size + 1, raw.size)).toString(Charsets.UTF_8))
    }
    @Synchronized fun write(json: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key())
        val data = byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        val out = file.startWrite()
        try { out.write(data); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); throw e }
    }
    private companion object { const val KEY_ALIAS = "ledger-lens-watch-only"; val keyLock = Any() }
}

class EncryptedStore(context: Context) {
    private val file = EncryptedFile(context, "portfolio.enc")
    fun load(): PortfolioState = file.read()?.let(::decode) ?: PortfolioState()
    fun save(state: PortfolioState) = file.write(encode(state))
    companion object {
        fun encode(s: PortfolioState): JSONObject {
            val accounts = JSONArray(s.accounts.map { a -> JSONObject().put("id", a.id).put("name", a.name).put("chain", a.chain.name).put("path", a.path).put("key", a.publicKey).put("address", a.address).put("at", a.importedAt).put("receiveIndex", a.receiveIndex).put("watchOnly", a.watchOnly).put("includedIn", a.includedIn) })
            val p = s.preferences
            val prefs = JSONObject().put("language", p.language).put("theme", p.theme).put("zeroBalance", p.hideZeroBalance).put("zeroValue", p.hideZeroValue).put("hidden", p.revealHidden).put("privacy", p.privacy).put("gap", p.scanGap).put("max", p.scanMax).put("blockfrost", p.blockfrostKey).put("alchemy", p.alchemyKey).put("tronGrid", p.tronGridKey)
                .put("currency", p.currency).put("countWatched", p.countWatched).put("appLock", p.appLock).put("lockGrace", p.lockGraceMinutes).put("redUp", p.redUp)
            val snapshots = JSONObject()
            s.snapshots.forEach { (id, snapshot) ->
                val assets = JSONArray(snapshot.assets.map { a ->
                    JSONObject().put("id", a.id).put("account", a.accountId).put("chain", a.chain.name).put("symbol", a.symbol).put("name", a.name).put("quantity", a.quantity.toPlainString()).put("contract", a.contract).put("decimals", a.decimals).put("hidden", a.hidden).put("balanceKnown", a.balanceKnown).apply {
                        a.quote?.let { put("quote", JSONObject().put("price", it.price.toPlainString()).put("state", it.state.name).put("at", it.at)) }
                    }
                })
                snapshots.put(id, JSONObject().put("assets", assets).put("at", snapshot.at).put("error", snapshot.error).put("limited", snapshot.scanLimited).put("warning", snapshot.warning).put("minor", snapshot.minor).put("complete", snapshot.complete).put("lastAttemptAt", snapshot.lastAttemptAt).put("highestUsedReceiveIndex", snapshot.highestUsedReceiveIndex))
            }
            val markets = JSONObject()
            s.spotMarkets.forEach { (pair, market) -> markets.put(pair, JSONObject().put("tradable", market.tradable).put("checkedAt", market.checkedAt)) }
            val transfers = JSONArray(s.transfers.map { t -> JSONObject().put("txid", t.txid).put("accountId", t.accountId).put("chain", t.chain.name).put("symbol", t.symbol).put("recipient", t.recipient).put("amount", t.amount).put("status", t.status.name).put("createdAt", t.createdAt).put("balanceUpdateAttempted", t.balanceUpdateAttempted).put("error", t.error).put("nonce", t.nonce).put("validUntil", t.validUntil) })
            return JSONObject().put("schema", 1).put("accounts", accounts).put("preferences", prefs).put("snapshots", snapshots).put("updated", s.updatedAt).put("spotMarkets", markets).put("transfers", transfers).put("watchlist", JSONArray(s.watchlist.map { it.name }))
                .put("tokenMeta", JSONObject().apply { s.tokenMeta.forEach { (id, m) -> put(id, JSONObject().put("symbol", m.symbol).put("name", m.name).put("decimals", m.decimals)) } })
                .put("receipts", JSONObject().apply { s.receipts.forEach { (id, log) -> put(id, JSONObject().put("at", log.at).put("attemptedAt", log.attemptedAt).put("error", log.error).put("more", log.more)
                    .put("rows", JSONArray(log.rows.map { r -> JSONObject().put("txid", r.txid).put("chain", r.chain.name).put("symbol", r.symbol).put("amount", r.amount).put("at", r.at).put("sender", r.sender).put("contract", r.contract) }))) } })
                .put("contacts", JSONArray(s.contacts.map { c -> JSONObject().put("id", c.id).put("name", c.name).put("chain", c.chain.name).put("address", c.address).put("at", c.addedAt) }))
                .apply { s.twdRate?.let { put("twdRate", JSONObject().put("price", it.price.toPlainString()).put("at", it.at)) } }
        }
        fun decode(root: JSONObject): PortfolioState {
            require(root.getInt("schema") == 1)
            val accounts = root.getJSONArray("accounts").let { rows -> (0 until rows.length()).map { rows.getJSONObject(it).let { a -> Account(a.getString("id"), a.getString("name"), Chain.valueOf(a.getString("chain")), a.getString("path"), a.getString("key"), a.getString("address"), a.getLong("at"), a.optInt("receiveIndex", 0).also { require(it in 0..MAX_RECEIVE_INDEX) }, a.optBoolean("watchOnly"), a.optString("includedIn").takeIf { it.isNotEmpty() }) } } }
            val p = root.getJSONObject("preferences")
            val preferences = Preferences(p.optString("language", "zh-TW"), p.optString("theme", "system"), p.optBoolean("zeroBalance"), p.optBoolean("zeroValue"), p.optBoolean("hidden"), p.optBoolean("privacy"), p.optInt("gap", 20).coerceIn(5, 100), p.optInt("max", 200).coerceIn(20, 1000), p.optString("blockfrost"), p.optString("alchemy"), p.optString("tronGrid"),
                p.optString("currency", "USDT").takeIf { it == "TWD" } ?: "USDT", p.optBoolean("countWatched"), p.optBoolean("appLock", true), p.optInt("lockGrace", 5).takeIf { it in LOCK_GRACE_MINUTES } ?: 5, p.optBoolean("redUp", true))
            val snapshots = root.getJSONObject("snapshots").let { all -> all.keys().asSequence().associateWith { id ->
                val snapshot = all.getJSONObject(id); val rows = snapshot.getJSONArray("assets")
                val assets = (0 until rows.length()).map { rows.getJSONObject(it).let { a ->
                    Asset(a.getString("id"), a.getString("account"), Chain.valueOf(a.getString("chain")), a.getString("symbol"), a.getString("name"), BigDecimal(a.getString("quantity")), a.optString("contract").takeIf { it.isNotEmpty() }, a.getInt("decimals"), a.optJSONObject("quote")?.let { q -> Quote(BigDecimal(q.getString("price")), QuoteState.valueOf(q.getString("state")), q.getLong("at")) }, a.optBoolean("hidden"), a.optBoolean("balanceKnown", true))
                } }
                AccountSnapshot(assets, snapshot.optString("error").takeIf { it.isNotEmpty() }, snapshot.getLong("at"), snapshot.optBoolean("limited"), snapshot.optString("warning").takeIf { it.isNotEmpty() }, snapshot.optBoolean("complete", true), snapshot.optLong("lastAttemptAt", if (accounts.any { it.id == id && it.chain == Chain.ADA }) snapshot.getLong("at") else 0), snapshot.optInt("highestUsedReceiveIndex", -1), snapshot.optString("minor").takeIf { it.isNotEmpty() })
            } }
            val markets = root.optJSONObject("spotMarkets")?.let { rows -> rows.keys().asSequence().filter { it.matches(Regex("[A-Z0-9]{1,32}USDT")) }.associateWith { pair ->
                val row = rows.getJSONObject(pair); SpotMarket(row.getBoolean("tradable"), row.getLong("checkedAt"))
            } }.orEmpty()
            val transfers = root.optJSONArray("transfers")?.let { rows -> (0 until rows.length()).map { index ->
                val t = rows.getJSONObject(index)
                TransferRecord(t.getString("txid"), t.getString("accountId"), Chain.valueOf(t.getString("chain")), t.getString("symbol"), t.getString("recipient"), t.getString("amount"), TransferStatus.valueOf(t.getString("status")), t.getLong("createdAt"), t.optBoolean("balanceUpdateAttempted"), t.optString("error").takeIf { it.isNotBlank() },
                    if (t.has("nonce")) t.getLong("nonce") else null, if (t.has("validUntil")) t.getLong("validUntil") else null)
            } }.orEmpty()
            val watchlist = root.optJSONArray("watchlist")?.let { rows ->
                val names = (0 until rows.length()).map { rows.optString(it) }.toSet()
                WatchCoin.entries.filter { it.name in names }.toSet()
            }.orEmpty()
            // Receipts can be downloaded again, so a damaged log must not lock the whole portfolio.
            val receipts = runCatching { root.optJSONObject("receipts")?.let { all -> all.keys().asSequence().associateWith { id ->
                val log = all.getJSONObject(id); val rows = log.getJSONArray("rows")
                ReceiptLog((0 until rows.length()).map { rows.getJSONObject(it).let { r ->
                    Receipt(r.getString("txid"), id, Chain.valueOf(r.getString("chain")), r.getString("symbol"), BigDecimal(r.getString("amount")).toPlainString(), r.getLong("at"), r.optString("sender").takeIf { it.isNotEmpty() }, r.optString("contract").takeIf { it.isNotEmpty() })
                } }, log.getLong("at"), log.getLong("attemptedAt"), log.optString("error").takeIf { it.isNotEmpty() }, log.optBoolean("more"))
            } } }.getOrNull().orEmpty()
            val contacts = root.optJSONArray("contacts")?.let { rows -> (0 until rows.length()).map { rows.getJSONObject(it).let { c -> Contact(c.getString("id"), c.getString("name"), Chain.valueOf(c.getString("chain")), c.getString("address"), c.getLong("at")) } } }.orEmpty()
            return PortfolioState(accounts, snapshots, preferences, contacts = contacts, updatedAt = if (root.isNull("updated")) null else root.getLong("updated"), spotMarkets = markets, transfers = transfers, watchlist = watchlist,
                twdRate = root.optJSONObject("twdRate")?.let { Quote(BigDecimal(it.getString("price")), QuoteState.STALE, it.getLong("at")) },
                tokenMeta = root.optJSONObject("tokenMeta")?.let { rows -> rows.keys().asSequence().associateWith { id -> rows.getJSONObject(id).let { TokenMeta(it.getString("symbol"), it.getString("name"), it.getInt("decimals")) } }.filterValues { it.decimals in 0..255 } }.orEmpty(), receipts = receipts)
        }
    }
}
