package com.phoneskate.app

import kotlin.math.abs
import kotlin.math.floor

data class Trick(val name: String, val base: Int)

/**
 * Axes (phone in portrait, like a skateboard pointing up the screen):
 *  x = across the board (nose-to-tail wrap: impossible/dolphin)
 *  y = along the long axis (kickflip / heelflip)
 *  z = perpendicular to the screen (shuvits)
 * Angles are accumulated degrees of rotation while in the air.
 */
object TrickClassifier {
    val ALL = listOf(
        "KICKFLIP", "HEELFLIP", "SHUVIT", "FS SHUVIT", "360 SHUVIT",
        "VARIAL KICKFLIP", "VARIAL HEELFLIP", "HARDFLIP", "INWARD HEELFLIP",
        "LASER FLIP", "360 FLIP", "IMPOSSIBLE", "DOLPHIN",
        "DOUBLE KICKFLIP", "TRIPLE KICKFLIP", "DOUBLE HEELFLIP", "TRIPLE HEELFLIP"
    )

    private fun prefix(n: Int) = when (n) {
        1 -> ""; 2 -> "DOUBLE "; 3 -> "TRIPLE "; else -> "QUAD "
    }

    fun classify(xDeg: Float, yDeg: Float, zDeg: Float, goofy: Boolean, leftHanded: Boolean): Trick? {
        var x = xDeg; var y = yDeg; var z = zDeg
        if (goofy) { y = -y; z = -z }
        if (leftHanded) { z = -z }

        val ty = floor(abs(y) / 360f + 0.3f).toInt()   // full flips
        val hz = floor(abs(z) / 180f + 0.3f).toInt()   // half turns
        val tx = floor(abs(x) / 360f + 0.3f).toInt()

        if (ty >= 1) {
            val kick = y > 0
            val same = (z > 0) == kick
            val name = when {
                hz >= 2 && kick -> "360 FLIP"
                hz >= 2 && !kick -> "LASER FLIP"
                hz == 1 && kick && same -> "VARIAL KICKFLIP"
                hz == 1 && kick && !same -> "HARDFLIP"
                hz == 1 && !kick && same -> "VARIAL HEELFLIP"
                hz == 1 && !kick && !same -> "INWARD HEELFLIP"
                else -> prefix(ty) + (if (kick) "KICKFLIP" else "HEELFLIP")
            }
            val base = when {
                hz >= 2 -> 300
                hz == 1 -> if (kick == same) 200 else 250
                else -> 100 * ty
            }
            return Trick(name, base)
        }
        if (hz >= 1) {
            val name = when {
                hz >= 2 -> "360 SHUVIT"
                z > 0 -> "SHUVIT"
                else -> "FS SHUVIT"
            }
            return Trick(name, if (hz >= 2) 150 else 80)
        }
        if (tx >= 1) {
            return if (x > 0) Trick("IMPOSSIBLE", 220) else Trick("DOLPHIN", 220)
        }
        return null
    }
}
