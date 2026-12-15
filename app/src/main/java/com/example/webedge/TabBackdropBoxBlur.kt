package com.example.webedge

/** One clamped, opaque RGB box pass with transposed output, exactly as the V3 backdrop.
 * Input and output are distinct arrays owned by the current capture; radius is 1..6.
 */
internal object TabBackdropBoxBlur {
    fun pass(input: IntArray, output: IntArray, width: Int, height: Int, radius: Int) {
        val count = radius * 2 + 1
        for (y in 0 until height) {
            val row = y * width
            var r = 0
            var g = 0
            var b = 0
            // Build the first clamped window, then advance by removing/adding one pixel.
            for (i in -radius..radius) {
                val c = input[row + i.coerceIn(0, width - 1)]
                r += (c ushr 16) and 255
                g += (c ushr 8) and 255
                b += c and 255
            }
            for (x in 0 until width) {
                output[x * height + y] = (0xff shl 24) or ((r / count) shl 16) or
                    ((g / count) shl 8) or (b / count)
                if (x == width - 1) break
                val leaving = input[row + (x - radius).coerceIn(0, width - 1)]
                val entering = input[row + (x + radius + 1).coerceIn(0, width - 1)]
                r += ((entering ushr 16) and 255) - ((leaving ushr 16) and 255)
                g += ((entering ushr 8) and 255) - ((leaving ushr 8) and 255)
                b += (entering and 255) - (leaving and 255)
            }
        }
    }
}
