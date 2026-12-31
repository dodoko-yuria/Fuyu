// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import android.content.Context
import android.widget.Toast
import dev.fuyu.app.R

internal fun shortcutFeedback(context: Context, accepted: Boolean) {
    if (!accepted) Toast.makeText(context, R.string.shortcut_unavailable, Toast.LENGTH_LONG).show()
}
