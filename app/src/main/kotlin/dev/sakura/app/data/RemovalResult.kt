package dev.sakura.app.data

data class RemovalResult(val removed: Int = 0, val failed: Int = 0, val cleanupFailed: Boolean = false) {
    operator fun plus(other: RemovalResult) = RemovalResult(removed + other.removed, failed + other.failed, cleanupFailed || other.cleanupFailed)
    fun message(): String = dev.sakura.app.uiText(dev.sakura.app.R.string.delete_result, removed, failed) +
        if (cleanupFailed) "\n" + dev.sakura.app.uiText(dev.sakura.app.R.string.ui_025) else ""
}
