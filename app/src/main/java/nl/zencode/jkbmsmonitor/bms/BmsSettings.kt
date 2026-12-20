package nl.zencode.jkbmsmonitor.bms

import android.content.Context
import androidx.core.content.edit

/** The BMS selection and the monitoring on/off state, kept in SharedPreferences. */
class BmsSettings(context: Context) {
    private val prefs = context.getSharedPreferences("bms", Context.MODE_PRIVATE)

    /** The saved selection, or null when none was ever saved (then: monitor the first JK BMS units found). */
    fun loadSelection(): List<BmsDeviceId>? {
        if (!prefs.getBoolean(KEY_SAVED, false)) return null
        val text = prefs.getString(KEY_SELECTION, "") ?: ""
        return text.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split('\t', limit = 2)
            if (parts.size == 2) BmsDeviceId(address = parts[0], name = parts[1]) else null
        }
    }

    fun saveSelection(selection: List<BmsDeviceId>) {
        prefs.edit {
            putBoolean(KEY_SAVED, true)
            putString(KEY_SELECTION, selection.joinToString("\n") { "${it.address}\t${it.name}" })
        }
    }

    fun loadMonitoring(): Boolean = prefs.getBoolean(KEY_MONITORING, true)

    fun saveMonitoring(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_MONITORING, enabled) }
    }

    private companion object {
        const val KEY_SAVED = "selection_saved"
        const val KEY_SELECTION = "selection"
        const val KEY_MONITORING = "monitoring"
    }
}
