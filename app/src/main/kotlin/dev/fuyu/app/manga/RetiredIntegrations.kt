// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.manga

import android.content.Context
import java.security.KeyStore

/** Remove credentials and per-title links left by the retired Shikimori integration. */
internal fun clearRemovedShikimoriData(context: Context) {
    context.getSharedPreferences("fuyu_shiki_links", Context.MODE_PRIVATE).edit().clear().apply()
    context.getSharedPreferences("fuyu_shiki_vault", Context.MODE_PRIVATE).edit().clear().apply()
    runCatching {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry("fuyu_shikimori_tokens")
    }
}
