package nl.zencode.jkbmsmonitor.bms

import android.content.Context
import androidx.core.content.edit

/** The BMS selection, kept in SharedPreferences. */
class BmsSettings(context: Context) {
    private val prefs = context.getSharedPreferences("bms", Context.MODE_PRIVATE)

    /** The saved selection, empty when none was ever saved. */
    fun loadSelection(): List<BmsDeviceId> {
        val text = prefs.getString(KEY_SELECTION, "") ?: ""
        return text.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split('\t', limit = 2)
            if (parts.size == 2) BmsDeviceId(address = parts[0], name = parts[1]) else null
        }
    }

    fun saveSelection(selection: List<BmsDeviceId>) {
        prefs.edit {
            putString(KEY_SELECTION, selection.joinToString("\n") { "${it.address}\t${it.name}" })
        }
    }

    private companion object {
        const val KEY_SELECTION = "selection"
    }
}
