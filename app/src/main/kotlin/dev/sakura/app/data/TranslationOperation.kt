package dev.sakura.app.data

import dev.sakura.app.R

enum class TranslationPhase(val label: Int, val running: Boolean = true, val cancellable: Boolean = true) {
    WAITING(R.string.operation_waiting), PREPARING(R.string.operation_preparing),
    TEXT(R.string.operation_translating), SAVING(R.string.operation_saving, cancellable = false),
    IMAGES(R.string.operation_images), COMPLETED(R.string.operation_completed, false, false),
    CANCELLED(R.string.operation_cancelled, false, false), ERROR(R.string.operation_error, false, false),
}

data class TranslationOperation(val phase: TranslationPhase, val done: Int = 0, val total: Int = 0) {
    val hasProgress: Boolean get() = phase == TranslationPhase.TEXT && total > 0
    fun description(): String = dev.sakura.app.uiText(phase.label) +
        if (hasProgress) " — ${(done.toLong() * 100 / total).coerceIn(0, 100)}%" else ""
}
