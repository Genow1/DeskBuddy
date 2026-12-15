package com.deskbuddy.app

/** Focus / break timer. Uses the wall clock, so it keeps time even if the screen changes. */
object Pomodoro {
    enum class Phase { IDLE, FOCUS, BREAK }

    var phase = Phase.IDLE
        private set
    var running = false
        private set
    var sessionsDone = 0
        private set

    var focusMs = 25 * 60_000L
    var breakMs = 5 * 60_000L

    /** Called on the main thread with the phase that just finished. */
    var onPhaseEnd: ((Phase) -> Unit)? = null

    private var endAt = 0L
    private var remainingWhenPaused = 0L

    fun remaining(): Long = when {
        running -> (endAt - System.currentTimeMillis()).coerceAtLeast(0L)
        phase == Phase.IDLE -> focusMs
        else -> remainingWhenPaused
    }

    fun total(): Long = if (phase == Phase.BREAK) breakMs else focusMs

    fun startOrPause() {
        if (running) {
            remainingWhenPaused = remaining()
            running = false
        } else {
            if (phase == Phase.IDLE) {
                phase = Phase.FOCUS
                remainingWhenPaused = focusMs
            }
            endAt = System.currentTimeMillis() + remainingWhenPaused
            running = true
        }
    }

    /** Sample state for screenshots: a focus session already part-way through. */
    fun demo(elapsedMs: Long) {
        phase = Phase.FOCUS
        running = true
        sessionsDone = 3
        endAt = System.currentTimeMillis() + focusMs - elapsedMs
    }

    fun reset() {
        phase = Phase.IDLE
        running = false
        remainingWhenPaused = 0L
    }

    fun skip() {
        if (phase != Phase.IDLE) finishPhase()
    }

    fun tick() {
        if (running && System.currentTimeMillis() >= endAt) finishPhase()
    }

    private fun finishPhase() {
        val ended = phase
        if (phase == Phase.FOCUS) {
            sessionsDone++
            phase = Phase.BREAK
            remainingWhenPaused = breakMs
        } else {
            phase = Phase.FOCUS
            remainingWhenPaused = focusMs
        }
        endAt = System.currentTimeMillis() + remainingWhenPaused
        running = true
        onPhaseEnd?.invoke(ended)
    }
}
