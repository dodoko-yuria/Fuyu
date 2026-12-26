package dev.sakura.app.data

internal class UndoAction(val message: String, val undo: () -> Unit)
