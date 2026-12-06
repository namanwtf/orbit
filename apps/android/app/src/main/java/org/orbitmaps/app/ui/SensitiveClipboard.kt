package org.orbitmaps.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

/**
 * The one way Orbit puts text on the clipboard (a plus code, coordinates, an
 * address, a place or a link to one): the clip is marked sensitive, so
 * Android 13+ does not show the copied text in its clipboard preview, where
 * someone looking at the screen could read where you are or are going. Older
 * versions ignore the mark. Every copy in the app goes through [copy].
 */
object SensitiveClipboard {
    /** `ClipDescription.EXTRA_IS_SENSITIVE` (API 33); the same key is safe to set on older versions. */
    const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

    /** Copies [text] under [label], marked sensitive. False when the clipboard could not be used. */
    fun copy(context: Context, label: String, text: String): Boolean = runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(label, text)
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        clipboard.setPrimaryClip(clip)
    }.isSuccess
}
