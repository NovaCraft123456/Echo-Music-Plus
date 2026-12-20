package dev.novacraft.echoplus.provider

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import dev.novacraft.echoplus.data.PrefsSchema

/**
 * Read-only bridge for the injected process.
 *
 * The Xposed API gives modules getRemotePreferences, which is the primary path. This provider is
 * the fallback for frameworks that report UnsupportedOperationException. It exposes only the
 * module preference document, never Echo Music data.
 */
class SettingsProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val ctx = context ?: return null
        val prefs = ctx.getSharedPreferences(PrefsSchema.PREFS_NAME, Context.MODE_PRIVATE)
        val cursor = MatrixCursor(arrayOf("key", "type", "value"))
        for ((key, value) in prefs.all) {
            if (!key.startsWith("ep_")) continue
            when (value) {
                is Boolean -> cursor.addRow(arrayOf<Any>(key, "boolean", if (value) "1" else "0"))
                is Float -> cursor.addRow(arrayOf<Any>(key, "float", value.toString()))
                is Int -> cursor.addRow(arrayOf<Any>(key, "int", value.toString()))
                is Long -> cursor.addRow(arrayOf<Any>(key, "int", value.toString()))
                is String -> cursor.addRow(arrayOf<Any>(key, "string", value))
            }
        }
        return cursor
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.echoplus.settings"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
