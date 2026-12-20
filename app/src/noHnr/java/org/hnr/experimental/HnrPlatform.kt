package org.hnr.experimental

import android.content.Context
import android.net.Uri

internal object HnrPlatform {
    const val available = false

    fun configure(context: Context, uri: Uri, name: String): String {
        error("此构建未包含 HNR")
    }
}
