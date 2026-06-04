package com.digrobotics.repcounter

/**
 * Detection parameters. Mirrors Profile from the Python prototype.
 * All bands in Hz, all times in seconds.
 */
data class Profile(
    val name: String = "hand_gripper",
    val sampleRate: Int = 48_000,
    val nFft: Int = 1024,
    val hop: Int = 256,

    val squeezeBandLo: Float = 3000f,
    val squeezeBandHi: Float = 8000f,
    val releaseBandLo: Float = 500f,
    val releaseBandHi: Float = 2500f,

    val sqKMad: Float = 3.5f,
    val sqFloor: Float = 0.15f,
    val rlKMad: Float = 3.5f,
    val rlFloor: Float = 0.10f,

    val sqRefractorySec: Float = 0.25f,
    val rlRefractorySec: Float = 0.20f,
    val coincidenceSec: Float = 0.08f,

    val setTimeoutSec: Float = 30f,
    val quietTimeoutSec: Float = 5f,
)
