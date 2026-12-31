// SPDX-License-Identifier: GPL-3.0-only
package dev.fuyu.app.ui

import dev.fuyu.app.data.ThemePalette
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Time is reset whenever animation stops. Long frames never move particles across the screen. */
internal class SnowClock {
    private var previous: Long? = null
    fun step(now: Long): Float {
        val last = previous
        previous = now
        return if (last == null || now <= last) 0f else ((now - last) / 1_000_000_000f).coerceIn(0f, .05f)
    }
}

/** A menu may hide falling snow while leaving the static title decoration in place. */
internal enum class WinterBlock { SNOW_ONLY, ALL }

internal data class WinterVisibility(val caps: Boolean, val snow: Boolean)

internal fun winterVisibility(
    palette: ThemePalette,
    reader: Boolean,
    blocks: Collection<WinterBlock>,
    input: Boolean,
): WinterVisibility {
    val caps = palette.winter && !reader && !input && WinterBlock.ALL !in blocks
    return WinterVisibility(caps = caps, snow = caps && WinterBlock.SNOW_ONLY !in blocks)
}

internal data class SnowParticle(
    var x: Float, var y: Float, val radius: Float, val speed: Float, val phase: Float, val opacity: Float,
)

internal class SnowField(private val width: Float, private val height: Float, seed: Int = 2027) {
    private val random = Random(seed)
    val particles = List(52) {
        SnowParticle(random.nextFloat() * width, random.nextFloat() * height,
            .6f + random.nextFloat(), 12f + random.nextFloat() * 20f,
            random.nextFloat() * (2 * PI).toFloat(), .30f + random.nextFloat() * .28f)
    }
    private var elapsed = 0f
    fun advance(seconds: Float) {
        if (width <= 0f || height <= 0f || seconds <= 0f) return
        val dt = seconds.coerceAtMost(.05f)
        elapsed = (elapsed + dt) % 600f
        particles.forEach { p ->
            p.x += sin(elapsed * .65f + p.phase) * 5f * dt
            p.y += p.speed * dt
            if (p.y > height + p.radius) {
                p.y = -p.radius
                p.x = random.nextFloat() * width
            }
            if (p.x < -p.radius) p.x = width + p.radius
            if (p.x > width + p.radius) p.x = -p.radius
        }
    }
}
