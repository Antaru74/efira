package com.efira.app.modem.sec

import android.util.Base64
import com.efira.app.modem.qc.CaComboSet
import com.efira.app.modem.qc.RootShell
import java.io.IOException

/**
 * Band combinations of a Pixel's Shannon modem (root), read from the files the modem loads them from ([UeCapConfig]).
 * The EN-DC / NR CA file is the one holding everything shared_modem_platform last handed the modem (its log,
 * `uecap_log_file-*`); the LTE CA file is the one of the same version (nothing names it). Among several, the one a root
 * module put in wins (Magisk, or KernelSU, whose meta-overlayfs keeps them in /data/adb/metamodule/mnt), else the one
 * chosen by name. Read-only; the files are up to 1 MB, so the result is cached while the log and the files stay the
 * same.
 */
class ShannonCombos {
    /**
     * The lists ([CaComboSet.files] names the two files), the carrier file's name, the LTE files to choose from when
     * the version does not decide (empty when it does), and when the modem last asked.
     */
    class Result(
        val set: CaComboSet,
        val nrFile: String,
        val lteFile: String?,
        val lteChoices: List<String>,
        val askedAt: Long,
        /** The source files by name, unchanged: the modem's log, the carrier file, the LTE file. */
        val sources: List<Pair<String, ByteArray>> = emptyList(),
    )

    /** Why the lists could not be read, with a readable message. */
    class Failure(val kind: Kind, message: String) : IOException(message) {
        enum class Kind { NO_ROOT, NO_LOG, NO_FILE }
    }

    private var cached: Pair<String, Result>? = null

    /** Reads the lists ([lteChoice]: the chosen LTE file, by name); throws [Failure]. Blocking. */
    @Synchronized
    fun read(lteChoice: String? = null): Result {
        val first = shell(
            """
            L=${'$'}(ls -t $LOG_DIR 2>/dev/null | grep '^uecap_log_file-' | head -1)
            if [ -n "${'$'}L" ]; then echo "log ${'$'}L ${'$'}(stat -c %Y $LOG_DIR/${'$'}L) ${'$'}(base64 -w0 $LOG_DIR/${'$'}L)"; fi
            echo "map ${'$'}(base64 -w0 $DIR/ap_plmn_mapping.binarypb 2>/dev/null)"
            O=${'$'}(getprop persist.vendor.modem.uecapconfig.ota.directory); [ -z "${'$'}O" ] && O=$OTA_DIR
            for d in $DIR "${'$'}O"; do [ -d "${'$'}d" ] && ls -l "${'$'}d" | while read -r m n u g s rest; do echo "file ${'$'}d ${'$'}s ${'$'}{rest##* }"; done; done
            for m in /data/adb/modules/*; do [ -e "${'$'}m/disable" ] || [ -e "${'$'}m/remove" ] || ls "${'$'}m/system/vendor/firmware/uecapconfig/" "/data/adb/metamodule/mnt/${'$'}{m##*/}/system/vendor/firmware/uecapconfig/" 2>/dev/null | grep -v -e ':${'$'}' -e '^${'$'}' | sed 's/^/module /'; done
            """.trimIndent(),
        )
        val logLine = first.firstOrNull { it.startsWith("log ") }?.split(' ')
            ?: throw Failure(Failure.Kind.NO_LOG, "no uecap_log_file")
        val logName = logLine.getOrNull(1).orEmpty()
        val askedAt = (logLine.getOrNull(2)?.toLongOrNull() ?: 0L) * 1000
        val logBytes = logLine.getOrNull(3)?.let(::decode)
        val log = logBytes?.let(UeCapConfig::nr) ?: throw Failure(Failure.Kind.NO_LOG, "$logName: not readable")
        val names = first.firstOrNull { it.startsWith("map ") }?.removePrefix("map ")?.trim()?.takeIf { it.isNotEmpty() }
            ?.let(::decode)?.let(UeCapConfig::carrierNames).orEmpty()
        // All files by path; one in the update directory wins over the system file of the same name.
        val files = first.filter { it.startsWith("file ") }.mapNotNull { line ->
            val parts = line.split(' ')
            val name = parts.getOrNull(3) ?: return@mapNotNull null
            if (!SAFE.matches(name) || !SAFE_DIR.matches(parts[1])) null else Listed(parts[1], name, parts[2].toLongOrNull() ?: 0L)
        }
        val modules = first.filter { it.startsWith("module ") }.map { it.removePrefix("module ").trim() }.toSet()
        val key = "$logName|${lteChoice.orEmpty()}|" + files.joinToString("|") { "${it.path}:${it.size}" }.hashCode()
        cached?.let { (known, result) -> if (known == key) return result }

        // The carrier file of the carrier the log's ID maps to (PLATFORM when the map names none).
        val carrier = names[log.id] ?: if (log.id == 0L) "PLATFORM" else null
        val nrListed = files.filter { listed ->
            val of = UeCapConfig.carrierOf(listed.name)
            of != null && of != "lte" && (carrier == null || of == carrier)
        }
        val lteListed = files.filter { UeCapConfig.carrierOf(it.name) == "lte" }
        val headers = headers(nrListed + lteListed)
        val nrSame = nrListed.filter { headers[it.path]?.let { h -> h.version == log.version && h.id == log.id } == true }
        val nrCandidates = nrSame.ifEmpty { nrListed.filter { headers[it.path]?.id == log.id } }
        if (nrCandidates.isEmpty()) throw Failure(Failure.Kind.NO_FILE, "no file of carrier ${carrier ?: log.id}")
        val nrBytes = HashMap<String, ByteArray>()
        val nrRead = contents(nrCandidates).mapNotNull { (listed, bytes) -> UeCapConfig.nr(bytes)?.let { nrBytes[listed.path] = bytes; listed to it } }
        val (nrPick, nrFile) = UeCapConfig.holding(log, nrRead)?.let { pick -> nrRead.first { it.first == pick } }
            ?: throw Failure(Failure.Kind.NO_FILE, "no file holds the ${log.size} combinations of $logName")

        // The LTE file of the carrier file's version; among several, the one a module put in, else [lteChoice].
        val lteSame = lteListed.filter { headers[it.path]?.version == nrFile.version }.ifEmpty { lteListed }
        val ltePick = lteSame.firstOrNull { it.name == lteChoice }
            ?: lteSame.singleOrNull()
            ?: lteSame.filter { it.name in modules }.singleOrNull()
            ?: lteSame.firstOrNull()
        val lteBytes = ltePick?.let { contents(listOf(it)).firstOrNull()?.second }
        val lteFile = lteBytes?.let(UeCapConfig::lte)
        val choices = if (lteSame.size > 1) lteSame.map { it.name }.sorted() else emptyList()

        val set = CaComboSet(
            lte = lteFile?.combos,
            endc = nrFile.endc,
            nrca = nrFile.nrca,
            lteVersion = null,
            nrVersion = null,
            unknown = emptySet(),
            at = askedAt,
            raw = emptyList(),
            files = listOfNotNull(nrPick.name, ltePick?.name?.takeIf { lteFile != null }),
        )
        val sources = listOfNotNull(
            logBytes?.let { logName to it },
            nrBytes[nrPick.path]?.let { nrPick.name to it },
            ltePick?.let { pick -> lteBytes?.takeIf { lteFile != null }?.let { pick.name to it } },
        )
        val result = Result(set, nrPick.name, ltePick?.name?.takeIf { lteFile != null }, choices, askedAt, sources)
        cached = key to result
        return result
    }

    private class Listed(val dir: String, val name: String, val size: Long) {
        val path: String get() = "$dir/$name"
    }

    private fun headers(listed: List<Listed>): Map<String, UeCapConfig.Header> {
        if (listed.isEmpty()) return emptyMap()
        val script = listed.joinToString("\n") { "echo \"${it.path} \$(head -c 32 ${it.path} | od -An -tx1 -v | tr -d ' \\n')\"" }
        return shell(script).mapNotNull { line ->
            val (path, hex) = line.split(' ').takeIf { it.size == 2 } ?: return@mapNotNull null
            UeCapConfig.header(hex.hexBytes())?.let { path to it }
        }.toMap()
    }

    private fun contents(listed: List<Listed>): List<Pair<Listed, ByteArray>> {
        if (listed.isEmpty()) return emptyList()
        val byPath = listed.associateBy { it.path }
        val script = listed.joinToString("\n") { "echo \"${it.path} \$(base64 -w0 ${it.path})\"" }
        return shell(script, timeoutMs = 60_000).mapNotNull { line ->
            val space = line.indexOf(' ')
            if (space < 0) return@mapNotNull null
            val file = byPath[line.substring(0, space)] ?: return@mapNotNull null
            decode(line.substring(space + 1))?.let { file to it }
        }
    }

    private fun shell(script: String, timeoutMs: Long = 30_000): List<String> {
        val result = RootShell.run(script, timeoutMs) ?: throw Failure(Failure.Kind.NO_ROOT, "no su")
        if (result.code != 0 && result.out.isBlank()) throw Failure(Failure.Kind.NO_ROOT, "su: exit ${result.code}")
        return result.out.lines()
    }

    private fun decode(text: String): ByteArray? = runCatching { Base64.decode(text.trim(), Base64.DEFAULT) }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun String.hexBytes(): ByteArray = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private companion object {
        const val DIR = "/vendor/firmware/uecapconfig"
        const val OTA_DIR = "/data/vendor/radio/ota_uecap"
        const val LOG_DIR = "/data/vendor/radio/modem_temp_file"
        /** Names passed to the shell verbatim, so nothing a shell would split into more than one word. */
        val SAFE = Regex("""[A-Za-z0-9_]+\.binarypb""")
        val SAFE_DIR = Regex("""/[A-Za-z0-9_/.\-]+""")
    }
}
