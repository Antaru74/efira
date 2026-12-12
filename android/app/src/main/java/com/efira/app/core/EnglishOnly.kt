package com.efira.app.core

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Forces English: the app's texts exist only in English, and code also formats with Locale.getDefault() (dates,
 * numbers), so every app context uses English whatever the phone's language. A phone already in English keeps its
 * own locale (en-GB stays en-GB).
 */
object EnglishOnly {
    /**
     * For attachBaseContext of the application, activity and service. Also undoes a negative system font weight
     * adjustment (MIUI's slider, fontWeightAdjustment), which thinned every weight in the app to the lightest; a
     * positive one (bold text) is kept.
     */
    fun wrap(base: Context): Context {
        val system = base.resources.configuration
        val foreign = system.locales[0].language != "en"
        val thinned = Build.VERSION.SDK_INT >= 31 && system.fontWeightAdjustment < 0
        if (!foreign && !thinned) return base
        // A delta, not a copy of the current configuration, which would freeze orientation, size, night mode etc.
        // fontScale 0 = not overridden (Configuration() defaults to 1, which would undo the system font size).
        val override = Configuration().apply {
            fontScale = 0f
            if (foreign) setLocales(LocaleList(Locale.ENGLISH))
            if (thinned) fontWeightAdjustment = 0
        }
        return base.createConfigurationContext(override)
    }

    /** Android resets the default locale to the system's on every configuration change: call this there too. */
    fun applyDefault() {
        if (Locale.getDefault().language != "en") LocaleList.setDefault(LocaleList(Locale.ENGLISH))
    }
}
