package top.mo3ta.recover.data.settings

import android.content.Context
import android.content.SharedPreferences

/** Lightweight SharedPreferences-backed settings (folders, recovery destination, scan toggles). */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var scanFolderUris: Set<String>
        get() = prefs.getStringSet(KEY_FOLDERS, emptySet()) ?: emptySet()
        set(value) {
            prefs.edit().putStringSet(KEY_FOLDERS, value).apply()
        }

    var destinationTreeUri: String?
        get() = prefs.getString(KEY_DESTINATION, null)
        set(value) {
            prefs.edit().putString(KEY_DESTINATION, value).apply()
        }

    var computeHashes: Boolean
        get() = prefs.getBoolean(KEY_HASHES, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HASHES, value).apply()
        }

    var includeHidden: Boolean
        get() = prefs.getBoolean(KEY_HIDDEN, false)
        set(value) {
            prefs.edit().putBoolean(KEY_HIDDEN, value).apply()
        }

    /** Deep integrity analysis (magic-byte sniffing + end-marker search). On by default. */
    var deepAnalyze: Boolean
        get() = prefs.getBoolean(KEY_DEEP_ANALYZE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_DEEP_ANALYZE, value).apply()
        }

    companion object {
        private const val PREFS_NAME = "mo3ta_recover_settings"
        private const val KEY_FOLDERS = "scan_folder_uris"
        private const val KEY_DESTINATION = "destination_tree_uri"
        private const val KEY_HASHES = "compute_hashes"
        private const val KEY_HIDDEN = "include_hidden"
        private const val KEY_DEEP_ANALYZE = "deep_analyze"
    }
}
