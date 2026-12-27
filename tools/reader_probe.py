#!/usr/bin/env python3
"""Add a timestamp probe to a disposable debug checkout for Android measurements."""
import sys
from pathlib import Path

root = Path(sys.argv[1])
source = root / "app/src/main/kotlin/dev/fuyu/app/manga/MangaReaderScreen.kt"
text = source.read_text()
needle = "fun tap(x: Float, y: Float) {"
if text.count(needle) != 1:
    raise SystemExit("Reader tap probe location changed")
text = text.replace(needle, needle + "\n        ReaderPerfProbe.onTap()")
needle = "fun transform(center: Offset, pan: Offset, factor: Float) {"
if text.count(needle) != 2:
    raise SystemExit("Reader transform probe location changed")
text = text.replace(needle, needle + "\n            ReaderPerfProbe.onTransform(factor)")
source.write_text(text)
probe = root / "app/src/debug/kotlin/dev/fuyu/app/manga/ReaderPerfProbe.kt"
probe.parent.mkdir(parents=True, exist_ok=True)
probe.write_text("""package dev.fuyu.app.manga

import android.os.SystemClock

object ReaderPerfProbe {
    @JvmField @Volatile var recognizedAt = 0L
    @JvmField @Volatile var tapCount = 0
    @JvmField @Volatile var transformCount = 0
    @JvmField @Volatile var lastFactor = 1f
    @JvmField @Volatile var zoomCount = 0
    fun onTap() { recognizedAt = SystemClock.uptimeMillis(); tapCount++ }
    fun onTransform(factor: Float) {
        lastFactor = factor
        transformCount++
        if (factor != 1f) zoomCount++
    }
}
""")
