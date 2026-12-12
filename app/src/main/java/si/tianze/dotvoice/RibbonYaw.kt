package si.tianze.dotvoice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Turn around the orb's top-to-bottom axis. Positive depth points toward the viewer. */
internal class RibbonYaw {
    var cosine = 1f
        private set
    var sine = 0f
        private set

    fun setDegrees(degrees: Float) {
        val radians = degrees * (PI.toFloat() / 180f)
        cosine = cos(radians)
        sine = sin(radians)
    }

    /** The authored x/y are the front-view projection. Return the new depth for lighting. */
    fun project(x: Float, y: Float, depth: Float, mesh: FloatArray, index: Int): Float {
        val fromScreen = 1f - depth / CAMERA_DISTANCE
        val worldX = x * fromScreen
        val turnedX = cosine * worldX + sine * depth
        val turnedDepth = cosine * depth - sine * worldX
        val toScreen = 1f / (1f - turnedDepth / CAMERA_DISTANCE)
        mesh[index] = turnedX * toScreen
        mesh[index + 1] = y * fromScreen * toScreen
        return turnedDepth
    }

    companion object {
        private const val CAMERA_DISTANCE = 380f // the glass sphere's radius is 100
    }
}
