package com.awaken.sightseeingtravel.ui.ar

import com.google.ar.core.Pose
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val EarthRadiusMeters = 6_371_000.0
private const val ReferenceCameraHeightMeters = 1.5f

/**
 * Converts geographic east/north offsets into the gravity-aligned ARCore world.
 * The reference fix and camera pose are captured once for all content in a session.
 */
internal class ArWorldAlignment private constructor(
    private val cameraPose: Pose,
    private val latitude: Double,
    private val longitude: Double,
    val northYawRadians: Double
) {
    fun anchorPose(latitude: Double, longitude: Double, elevationMeters: Float): Pose {
        val meanLatitude = Math.toRadians((this.latitude + latitude) * 0.5)
        val north = Math.toRadians(latitude - this.latitude) * EarthRadiusMeters
        val longitudeDelta = (longitude - this.longitude + 540.0) % 360.0 - 180.0
        val east = Math.toRadians(longitudeDelta) * EarthRadiusMeters * cos(meanLatitude)
        val origin = cameraPose.translation
        return Pose.makeTranslation(
            origin[0] + (east * cos(northYawRadians) + north * sin(northYawRadians)).toFloat(),
            origin[1] + elevationMeters - ReferenceCameraHeightMeters,
            origin[2] + (east * sin(northYawRadians) - north * cos(northYawRadians)).toFloat()
        )
    }

    fun modelYawDegrees(bearingDegrees: Float): Float =
        (-Math.toDegrees(northYawRadians) - bearingDegrees).toFloat()

    fun bearingDegrees(worldX: Float, worldZ: Float): Float {
        val east = worldX * cos(northYawRadians) + worldZ * sin(northYawRadians)
        val north = worldX * sin(northYawRadians) - worldZ * cos(northYawRadians)
        return ((Math.toDegrees(atan2(east, north)) + 360.0) % 360.0).toFloat()
    }

    companion object {
        fun fromCamera(pose: Pose, latitude: Double, longitude: Double, headingDegrees: Float): ArWorldAlignment? {
            if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || !headingDegrees.isFinite()) return null
            val forward = pose.rotateVector(floatArrayOf(0f, 0f, -1f))
            if (hypot(forward[0], forward[2]) < 0.5f) return null
            val cameraYaw = atan2(forward[0].toDouble(), -forward[2].toDouble())
            return ArWorldAlignment(pose, latitude, longitude, cameraYaw - Math.toRadians(headingDegrees.toDouble()))
        }
    }
}
