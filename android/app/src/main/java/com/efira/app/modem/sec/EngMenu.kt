package com.efira.app.modem.sec

import android.content.Context
import com.efira.app.modem.qc.RootHelper
import org.json.JSONObject
import java.io.IOException

/** One line of the modem's engineering menu: the number that selects it and its text ("4)LTE_3[*]"). */
class EngLine(val number: Int, val text: String) {
    /** The text without its key ("4)") and its mark ("[*]", "[ ]"): "LTE_3". */
    val label: String
        get() = text.replace(KEY, "").replace(MARK, "").trim()

    /** True for "[*]", false for "[ ]" or a selectable line without a mark, null for a line that is not an item. */
    val checked: Boolean?
        get() = when {
            text.contains("[*]") -> true
            text.contains("[ ]") -> false
            KEY.containsMatchIn(text) -> false
            else -> null
        }

    override fun toString(): String = "$number:$text"

    private companion object {
        val KEY = Regex("^\\s*\\w{1,2}\\)")
        val MARK = Regex("\\[[* ]]")
    }
}

/**
 * A menu screen as the modem drew it. [stale]: the modem drew nothing new for the request; [why]: the helper's reason
 * when it got no screen at all.
 */
class EngScreen(val lines: List<EngLine>, val level: Int, val stale: Boolean, val why: String? = null) {
    val title: String get() = lines.firstOrNull { !it.text.startsWith("Notice!") }?.text.orEmpty()

    /** The item labelled exactly [label] (ignoring case), or null. */
    fun item(label: String): EngLine? = lines.firstOrNull { it.label.equals(label, ignoreCase = true) && it.checked != null }

    fun has(text: String): Boolean = lines.any { it.text.contains(text, ignoreCase = true) }

    override fun toString(): String = lines.joinToString(" | ")
}

/**
 * Thrown when the phone has no modem engineering menu, as on Samsung's Galaxy firmware (neither the AIDL nor the HIDL
 * service exists; seen on an Exynos 2200 with One UI 8). [detail]: the helper's message, for the journal.
 */
class NoMenu(val detail: String) : IOException(NO_MENU)

const val NO_MENU = "Not on this phone yet: the app sets these through the modem's engineering menu, and this firmware has none (Pixel phones do)."

/** The helper's error text for a missing HAL (modemd/eng, EngMenu.java). */
private const val NO_HAL = "no engineering HAL"

/**
 * Returns [this] answer, or throws [NoMenu] when it says the phone has no engineering HAL. Applies to every request:
 * reading the locks starts with the frequency lock request, which bypasses the menu screens.
 */
internal fun JSONObject.orNoMenu(): JSONObject {
    if (!optBoolean("ok") && NO_HAL in optString("error")) throw NoMenu(optString("error"))
    return this
}

/**
 * Whether [said], the outcome of reading or changing the locks, means the phone has no engineering menu: [NO_MENU] or
 * the helper's raw error.
 */
fun saysNoMenu(said: String?): Boolean = said != null && (said == NO_MENU || NO_HAL in said)

/**
 * A Shannon modem's engineering menu (*#*#4412#*#*), driven through the root helper
 * modemd/eng, which talks to the vendor RIL's HAL (HIDL up to the Pixel 9, AIDL on the Pixel 10; apps may not). Each
 * step waits for the next screen the modem draws. One caller at a time; calls block, so keep them off the main thread.
 */
class EngMenu(context: Context) {
    private val helper = RootHelper(
        context, asset = "modem/efira-engd.dex", process = "efira-engd", socketName = "efira_eng",
        version = HELPER_VERSION, javaMain = "com.efira.modemd.EngMenu",
    )

    /** Opens the menu's "Network Setting" and selects the SIM ([slot] from 0). */
    fun open(slot: Int): EngScreen {
        val request = JSONObject().put("cmd", "open").put("part", NETWORK_SETTING)
        helper.ensure()
        var screen = try {
            ask(request)
        } catch (failure: IOException) {
            // The helper exits after an idle minute while the connection stays open: retry from the start.
            if (failure is com.efira.app.modem.qc.RootFailure) throw failure
            helper.ensure()
            ask(request)
        }
        // The first screen may be a stale one (the menu was just closed) or a late page from the step before instead
        // of the SIM choice: ask again.
        var again = 0
        while (true) {
            if (screen.has("Select SIM")) {
                val sim = screen.lines.firstOrNull { it.label.equals("SIM ${slot + 1}", ignoreCase = true) }
                    ?: throw IOException("the menu has no SIM ${slot + 1}")
                screen = select(sim)
            }
            if (screen.has("Network Setting")) return screen
            if (again++ == 2) throw IOException(screen.why ?: "the menu opened on «${screen.title}»")
            Thread.sleep(150)
            screen = ask(request)
        }
    }

    /** Whether the menu answers at all (not while the modem restarts): first screen within [waitMs], then closed. */
    fun answers(waitMs: Long = 800): Boolean {
        helper.ensure()
        val screen = ask(JSONObject().put("cmd", "open").put("part", NETWORK_SETTING).put("wait", waitMs))
        close()
        return !screen.stale && screen.has("Select SIM")
    }

    /**
     * Opens a part of the menu by the vendor's numbering (0 "Menu", 1 "Network Setting", 2 "Monitoring") on its first
     * screen (the SIM choice), for manual browsing.
     */
    fun openPart(part: Int): EngScreen {
        val request = JSONObject().put("cmd", "open").put("part", part)
        helper.ensure()
        return try {
            ask(request)
        } catch (failure: IOException) {
            if (failure is com.efira.app.modem.qc.RootFailure) throw failure
            helper.ensure()
            ask(request)
        }
    }

    /** The screen the modem drew last; changing screens such as "Monitoring" are redrawn by the modem itself. */
    fun current(): EngScreen = ask(JSONObject().put("cmd", "screen"))

    fun select(number: Int): EngScreen = ask(JSONObject().put("cmd", "select").put("line", number))

    /**
     * Selects [line], for steps whose page comes a few hundred ms after a notice ("Done"). Returns the screen
     * containing [until], waited for up to [UNTIL_MS] after the first screen (sometimes it never comes; then the last
     * one). [quiet]: how long the modem must draw nothing more (the NR mode draws its page twice).
     */
    fun select(line: EngLine, until: String? = null, quiet: Long? = null): EngScreen =
        ask(JSONObject().put("cmd", "select").put("line", line.number).apply {
            if (until != null) put("until", until).put("until_ms", UNTIL_MS)
            if (quiet != null) put("quiet", quiet)
        })

    /**
     * The frequency lock of a SIM ([slot] from 0) as the vendor RIL reports it (the menu does not show it): mode (1
     * locked), technology (3 LTE), LTE PCI and EARFCN, GSM ARFCN, WCDMA PSC and UARFCN. NR SA locks are not included.
     */
    fun lock(slot: Int, waitMs: Long? = null): IntArray {
        val reply = reach(JSONObject().put("cmd", "lock").put("phone", slot).apply { if (waitMs != null) put("wait", waitMs) })
        if (!reply.optBoolean("ok")) throw IOException(reply.optString("error", "the modem did not say what it is locked to"))
        val numbers = reply.optJSONArray("lock") ?: throw IOException("the modem did not say what it is locked to")
        return IntArray(numbers.length()) { numbers.optInt(it) }
    }

    /**
     * Releases the lock [lock] reads (LTE, GSM, WCDMA). The menu's "Freq Lock Reset" does not: it keeps the mode,
     * channel and PCI, and the modem returns to them after a reboot.
     */
    fun unlock(slot: Int) {
        val reply = reach(JSONObject().put("cmd", "unlock").put("phone", slot))
        if (!reply.optBoolean("ok")) throw IOException(reply.optString("error", "the modem did not let go of the lock"))
        if (reply.optInt("result", -1) != 0) throw IOException("the modem did not let go of the lock")
    }

    /**
     * The network a subscription is held to by Android's manual network selection (the menu has none; telephony lets
     * the root helper ask): whether one is chosen, and its code ("26201"; empty when automatic or not reported).
     */
    fun network(subscription: Int): Pair<Boolean, String> {
        val reply = reach(JSONObject().put("cmd", "plmn").put("sub", subscription))
        if (!reply.optBoolean("ok")) throw IOException(reply.optString("error", "telephony did not say which network is chosen"))
        return (reply.optInt("mode") == MANUAL) to reply.optString("plmn")
    }

    /**
     * Holds the subscription to network [code] (MCC and MNC together), or with null returns to automatic selection.
     * False when the phone did not register in [code] (rejected or not found); Android keeps the choice even then.
     */
    fun chooseNetwork(subscription: Int, code: String?): Boolean {
        val request = if (code != null) JSONObject().put("cmd", "plmn_set").put("sub", subscription).put("plmn", code) else JSONObject().put("cmd", "plmn_auto").put("sub", subscription)
        val reply = reach(request)
        if (!reply.optBoolean("ok")) throw IOException(reply.optString("error", "telephony refused the network selection"))
        // Still searching (an absent network is searched for a while); the choice is set anyway.
        if (reply.optBoolean("pending") || reply.optBoolean("result")) return true
        if (code == null) throw IOException("the modem did not go back to its own choice")
        return false
    }

    /** Has Android store the subscription's usage setting and pass it to the modem (AndroidUsage reads it). */
    fun chooseUsage(subscription: Int, usage: com.efira.app.modem.UsageSetting) {
        val reply = reach(JSONObject().put("cmd", "usage_set").put("sub", subscription).put("usage", com.efira.app.modem.AndroidUsage.number(usage)))
        if (!reply.optBoolean("ok")) throw IOException(reply.optString("error", "telephony refused the usage setting"))
        if (!reply.optBoolean("result")) throw IOException("Android did not keep the usage setting")
    }

    /**
     * Restarts the modem alone (telephony's rebootModem; the phone stays up, a few seconds without service), which is
     * when the modem applies or drops a lock. False when telephony refuses.
     */
    fun restartModem(slot: Int): Boolean {
        val reply = reach(JSONObject().put("cmd", "restart").put("phone", slot))
        return reply.optBoolean("ok") && (reply.optBoolean("pending") || reply.optBoolean("result"))
    }

    /**
     * Turns one SIM's radio ([subscription]) off as in airplane mode, or back on; the other SIM stays up. Unless the
     * app turns it back on, it comes on by itself after 20 seconds.
     */
    fun radio(on: Boolean, subscription: Int) {
        val reply = reach(JSONObject().put("cmd", "radio").put("on", on).put("sub", subscription))
        if (!reply.optBoolean("ok")) throw IOException(reply.optString("error", "telephony refused to switch the radio"))
    }

    /** A request outside the menu; retried from the start if the helper exited after an idle minute. */
    private fun reach(request: JSONObject): JSONObject {
        helper.ensure()
        val reply = try {
            helper.request(request)
        } catch (failure: IOException) {
            if (failure is com.efira.app.modem.qc.RootFailure) throw failure
            helper.ensure()
            helper.request(request)
        }
        // Outside the try so a phone without the menu is not asked twice.
        return reply.orNoMenu()
    }

    /** Selects the item [label] of [screen]; fails when there is none. [until], [quiet]: as for [select]. */
    fun pick(screen: EngScreen, label: String, until: String? = null, quiet: Long? = null): EngScreen =
        select(screen.item(label) ?: throw IOException("no «$label» in «${screen.title}»"), until, quiet)

    fun back(): EngScreen = ask(JSONObject().put("cmd", "back"))

    fun type(text: String): EngScreen = ask(JSONObject().put("cmd", "text").put("text", text))

    fun close() {
        runCatching { helper.request(JSONObject().put("cmd", "close")) }
    }

    fun shutdown() {
        Thread { runCatching { helper.stop() } }.start()
    }

    private fun ask(request: JSONObject): EngScreen {
        // Galaxy firmware (Samsung's RIL, not the Pixel one) has no menu: reported as NoMenu, the HAL's name kept for
        // the journal.
        val reply = helper.request(request).orNoMenu()
        if (!reply.optBoolean("ok")) throw IOException(reply.optString("error", "the menu refused"))
        val raw = reply.optJSONArray("lines")
        val lines = ArrayList<EngLine>()
        if (raw != null) for (index in 0 until raw.length()) {
            val pair = raw.optJSONArray(index) ?: continue
            lines += EngLine(pair.optInt(0), pair.optString(1))
        }
        return EngScreen(lines, reply.optInt("level", -1), reply.optBoolean("stale"), reply.optString("why").ifEmpty { null })
    }

    private companion object {
        /** modemd/eng's VERSION. */
        const val HELPER_VERSION = "9"

        /** How long to wait for a page behind a notice (it comes 0.4–1.2 s after the step on an Exynos 5400). */
        const val UNTIL_MS = 1_500L
        const val NETWORK_SETTING = 1

        /** TelephonyManager.NETWORK_SELECTION_MODE_MANUAL. */
        const val MANUAL = 2
    }
}
