package com.digrobotics.repcounter

/**
 * Counts reps, manages auto-start/auto-stop/auto-reset.
 *
 * IDLE → first squeeze → COUNTING (count = 1, set timer starts)
 * COUNTING → squeeze → count++
 * COUNTING → set timeout OR quiet timeout → DONE (count freezes)
 * DONE → next squeeze → COUNTING (count = 1, fresh set)
 */
class SetController(@Volatile var profile: Profile) {

    enum class State { IDLE, COUNTING, DONE }

    @Volatile var state: State = State.IDLE
        private set
    @Volatile var count: Int = 0
        private set

    private var setStartTime: Float = 0f
    private var lastEventTime: Float = 0f
    private val squeezeTimes = mutableListOf<Float>()
    private val releaseTimes = mutableListOf<Float>()

    /** Snapshot of completed set times, for the UI timeline. */
    fun squeezeTimesSnapshot(): List<Float> = squeezeTimes.toList()
    fun releaseTimesSnapshot(): List<Float> = releaseTimes.toList()

    fun handleEvent(t: Float, kind: StreamingDetector.Event.Kind) {
        when (kind) {
            StreamingDetector.Event.Kind.SQUEEZE -> {
                if (state == State.IDLE || state == State.DONE) {
                    state = State.COUNTING
                    count = 1
                    setStartTime = t
                    lastEventTime = t
                    squeezeTimes.clear(); squeezeTimes.add(t)
                    releaseTimes.clear()
                } else {
                    count++
                    lastEventTime = t
                    squeezeTimes.add(t)
                }
            }
            StreamingDetector.Event.Kind.RELEASE -> {
                if (state == State.COUNTING) {
                    lastEventTime = t
                    releaseTimes.add(t)
                }
            }
        }
    }

    /** Call regularly with the audio clock. Returns true if state just transitioned to DONE. */
    fun tick(currentTime: Float): Boolean {
        if (state != State.COUNTING) return false
        val elapsed = currentTime - setStartTime
        val quiet = currentTime - lastEventTime
        if (elapsed >= profile.setTimeoutSec || quiet >= profile.quietTimeoutSec) {
            state = State.DONE
            return true
        }
        return false
    }

    fun remaining(currentTime: Float): Float {
        if (state != State.COUNTING) return profile.setTimeoutSec
        return (profile.setTimeoutSec - (currentTime - setStartTime)).coerceAtLeast(0f)
    }

    fun cadenceRpm(): Float {
        if (squeezeTimes.size < 2) return 0f
        var sum = 0f
        for (i in 1 until squeezeTimes.size) sum += squeezeTimes[i] - squeezeTimes[i - 1]
        val mean = sum / (squeezeTimes.size - 1)
        return if (mean > 0f) 60f / mean else 0f
    }

    fun consistencyStdSec(): Float {
        if (squeezeTimes.size < 3) return 0f
        val intervals = FloatArray(squeezeTimes.size - 1) {
            squeezeTimes[it + 1] - squeezeTimes[it]
        }
        val mean = intervals.average().toFloat()
        var s2 = 0f
        for (x in intervals) { val d = x - mean; s2 += d * d }
        return kotlin.math.sqrt(s2 / intervals.size)
    }

    fun reset() {
        state = State.IDLE
        count = 0
        squeezeTimes.clear()
        releaseTimes.clear()
    }
}
