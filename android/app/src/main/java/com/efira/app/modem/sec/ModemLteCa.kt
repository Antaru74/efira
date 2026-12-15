package com.efira.app.modem.sec

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Process
import android.util.Base64
import com.efira.app.modem.qc.CaCombo
import com.efira.app.modem.qc.RootShell
import java.io.File
import java.io.IOException

/**
 * The LTE CA combinations a Pixel's Exynos 5123 or 5300 modem keeps in NV ([LteCaNv]), read (root) from the carrier
 * configuration it loaded them from: `vendor.ril.modem.cfg.carrier_id<slot>` names the carrier the modem configured
 * (0: the wildcard set), `cfg.db` its confseqs in load order. The LTE CA ones come as sets of a common part and its
 * pieces (`lte_ca_common`, `lte_ca_0`, `lte_ca_1`; also `lte_ca_b3_*`), loaded one after another; one
 * `AT+GOOGGETNV` of `UECAPA_REL10_CA_COMB_NUM` tells which one the modem holds. Without that answer the last one loaded
 * is taken and [checked] is false, unless the sets are for hardware variants (`lte_ca_0x242`, Exynos 5300): the last
 * may be another model's, so there is no list. Neither is there one where the NV count matches no set (edited by AT).
 */
class ModemLteCa(
    val combos: List<CaCombo>,
    /** The carrier configured, as cfg.db names it ("default" for the wildcard set). */
    val carrier: String,
    /** The confseqs of the set, by name ("lte_ca_0.common"), with their bytes, for sharing. */
    val files: List<Pair<String, ByteArray>>,
    /** The modem's own NV count matched the set's. */
    val checked: Boolean,
    /** When it was read. */
    val at: Long = System.currentTimeMillis(),
) {
    class Reader(private val context: Context, private val nv: ShannonNv) {
        private var cached: Pair<String, ModemLteCa?>? = null

        /** The list for SIM [slot]'s configuration; null where this modem keeps none in NV. Blocking; throws on read errors. */
        @Synchronized
        fun read(slot: Int): ModemLteCa? {
            if (!ShannonNv.pixel) return null
            val db = File(context.cacheDir, "cfg.db")
            val uid = Process.myUid()
            val first = run(
                """
                echo "id ${'$'}(getprop vendor.ril.modem.cfg.carrier_id$slot)"
                echo "sum ${'$'}(cat $DIR/cfg.sha2 2>/dev/null | head -c 64)"
                cp $DIR/cfg.db '${db.absolutePath}' && chown $uid:$uid '${db.absolutePath}' && chmod 600 '${db.absolutePath}' && echo copied
                """.trimIndent(),
            )
            val id = first.value("id")?.toIntOrNull()
            if (id == null) {
                db.delete()
                return null
            }
            if ("copied" !in first) throw IOException("$DIR/cfg.db could not be read")
            val key = "${nv.firmware}|$id|${first.value("sum")}"
            cached?.let { (known, result) -> if (known == key) { db.delete(); return result } }
            val (carrier, hashes) = try {
                SQLiteDatabase.openDatabase(db.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { sql -> confseqsOf(sql, id) }
            } finally {
                db.delete()
            }
            val result = if (hashes.isEmpty()) null else pick(carrier, load(hashes), slot)
            // Without the modem's answer, ask again next time.
            if (hashes.isEmpty() || result?.checked == true) cached = key to result
            return result
        }

        /** The carrier's name and its confseqs in load order, following parents where it has none of its own. */
        private fun confseqsOf(sql: SQLiteDatabase, id: Int): Pair<String, List<String>> {
            var at: String? = id.toString()
            val seen = HashSet<String>()
            while (at != null && seen.add(at)) {
                var parent: String? = null
                var table: String? = null
                sql.rawQuery("SELECT parent_id, confman FROM confmap WHERE carrier_id = ?", arrayOf(at)).use { row ->
                    if (row.moveToFirst()) {
                        parent = row.getString(0)?.takeIf { it.isNotBlank() }
                        table = row.getString(1)
                    }
                }
                val name = table?.takeIf { HASH.matches(it) }
                if (name != null) {
                    val hashes = ArrayList<String>()
                    sql.rawQuery("SELECT confseq FROM confman_$name", null).use { row -> while (row.moveToNext()) row.getString(0)?.let(hashes::add) }
                    val carrier = if (id == 0) "default" else sql.rawQuery("SELECT name FROM confnames WHERE carrier_id = ?", arrayOf(id.toString())).use { row ->
                        if (row.moveToFirst()) row.getString(0) else null
                    } ?: id.toString()
                    return carrier to hashes.filter { HASH.matches(it) }
                }
                at = parent
            }
            return (if (id == 0) "default" else id.toString()) to emptyList()
        }

        /** Each confseq of [hashes] that sets LTE CA values, in load order (a file listed twice, twice). */
        private fun load(hashes: List<String>): List<Pair<Confseq, ByteArray>> {
            val distinct = hashes.distinct()
            val script = distinct.joinToString("\n") { "echo \"$it \$(base64 -w0 $DIR/confseqs/$it)\"" }
            val read = HashMap<String, Pair<Confseq, ByteArray>>()
            for (line in run(script, 60_000)) {
                val space = line.indexOf(' ')
                if (space < 0) continue
                val hash = line.substring(0, space)
                val bytes = runCatching { Base64.decode(line.substring(space + 1).trim(), Base64.DEFAULT) }.getOrNull() ?: continue
                val confseq = Confseq.parse(bytes) ?: continue
                if (confseq.name.startsWith("lte_ca")) read[hash] = confseq to bytes
            }
            return hashes.mapNotNull { read[it] }
        }

        /** The set the modem holds, by its NV count; else the last loaded, unchecked. */
        private fun pick(carrier: String, loaded: List<Pair<Confseq, ByteArray>>, slot: Int): ModemLteCa? {
            val sets = LinkedHashMap<String, MutableList<Pair<Confseq, ByteArray>>>()
            for (entry in loaded) {
                val group = group(entry.first.name)
                // A set loaded again counts from its last load.
                sets.remove(group)?.let { sets[group] = it } ?: run { sets[group] = ArrayList() }
                sets.getValue(group) += entry
            }
            val counted = sets.mapNotNull { (_, list) ->
                val values = LteCaNv.merge(list.map { it.first })
                LteCaNv.count(values)?.let { Triple(list, values, it) }
            }
            if (counted.isEmpty()) return null
            val held = runCatching { nv.read(listOf(NUM_NAME))[NUM_NAME] }.getOrNull()?.elements?.firstOrNull()?.let { bytes ->
                bytes.foldIndexed(0) { index, sum, byte -> sum or ((byte.toInt() and 0xFF) shl (8 * index)) }
            }
            val counts = counted.joinToString { "${group(it.first.first().first.name)} ${it.third}" }
            val chosen = if (held != null) {
                counted.lastOrNull { it.third == held } ?: run {
                    com.efira.app.modem.ModemJournal.add("LTE combinations: the modem holds $held, its configuration $carrier sets $counts", slot)
                    return null
                }
            } else if (sets.keys.any(::perHardware)) {
                com.efira.app.modem.ModemJournal.add("LTE combinations: no NV count over AT to pick this phone's of $carrier ($counts)", slot)
                return null
            } else {
                com.efira.app.modem.ModemJournal.add("LTE combinations: no NV count over AT, took the last of $carrier ($counts)", slot)
                counted.last()
            }
            val (list, values) = chosen
            return ModemLteCa(LteCaNv.combos(values), carrier, list.distinctBy { it.first.name }.map { it.first.name to it.second }, held != null)
        }

        private fun run(script: String, timeoutMs: Long = 30_000): List<String> {
            val result = RootShell.run(script, timeoutMs) ?: throw IOException("root did not answer")
            if (result.code != 0 && result.out.isBlank()) throw IOException("su: exit ${result.code}")
            return result.out.lines()
        }

        private fun List<String>.value(key: String): String? =
            firstOrNull { it.startsWith("$key ") }?.removePrefix("$key ")?.trim()?.takeIf { it.isNotEmpty() }
    }

    companion object {
        private const val DIR = "/vendor/firmware/carrierconfig"
        private const val NUM_NAME = "UECAPA_REL10_CA_COMB_NUM"

        /** A cfg.db table or confseq name: a SHA-1, so nothing a shell or SQL would read as more than one word. */
        private val HASH = Regex("[0-9a-f]{40}")

        /** "lte_ca_b3_0.common" → "lte_ca_b3": the set a confseq belongs to. */
        internal fun group(name: String): String = name.substringBefore('.').replace(Regex("_(common|\\d+)$"), "")

        /** A set for some hardware variants only, named by their mask ("lte_ca_0x242"). */
        internal fun perHardware(group: String): Boolean = Regex("lte_ca_0x[0-9A-Fa-f]+").matches(group)
    }
}
