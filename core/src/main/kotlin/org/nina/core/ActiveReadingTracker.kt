package org.nina.core

class ActiveReadingTracker(
    private val bookId: String,
    private val deviceId: String,
    private val startedAtEpochMillis: Long,
    private val startProgress: Double = 0.0,
    private val inactivityTimeoutMillis: Long = 600_000,
    private val monotonicNowMillis: () -> Long,
) {
    private val id = java.util.UUID.randomUUID().toString()
    private var lastObserved = monotonicNowMillis()
    private var lastActivity = lastObserved
    private var committedMillis = 0L
    private var provisionalMillis = 0L
    private var foreground = true
    private var screenOn = true
    private var idle = false
    private var endProgress = startProgress
    private var lastEpochMillis = startedAtEpochMillis
    private var finished: ReadingSession? = null

    init {
        require(bookId.isNotBlank() && deviceId.isNotBlank())
        require(startedAtEpochMillis >= 0)
        require(startProgress.isFinite() && startProgress in 0.0..1.0)
        require(inactivityTimeoutMillis in 300_000L..1_800_000L)
    }

    @Synchronized
    fun activity(progression: Double = endProgress) {
        if (finished != null) return
        require(progression.isFinite() && progression in 0.0..1.0)
        observe()
        commitProvisional()
        lastActivity = lastObserved
        idle = false
        endProgress = progression
    }

    fun interaction(progression: Double = endProgress) = activity(progression)

    @Synchronized
    fun setForeground(value: Boolean) {
        if (finished != null || foreground == value) return
        observe()
        commitProvisional()
        foreground = value
        lastActivity = lastObserved
        idle = false
    }

    @Synchronized
    fun setScreenOn(value: Boolean) {
        if (finished != null || screenOn == value) return
        observe()
        commitProvisional()
        screenOn = value
        lastActivity = lastObserved
        idle = false
    }

    /** Persist the same id every 30 seconds; later checkpoints may retract an idle interval. */
    @Synchronized
    fun checkpoint(epochMillis: Long): ReadingSession {
        finished?.let { return it }
        observe()
        lastEpochMillis = maxOf(lastEpochMillis, epochMillis, startedAtEpochMillis)
        return ReadingSession(id, bookId, deviceId, startedAtEpochMillis, lastEpochMillis,
            saturatedAdd(committedMillis, provisionalMillis), startProgress, endProgress, finalized = false)
    }

    @Synchronized
    fun finish(epochMillis: Long): ReadingSession {
        finished?.let { return it }
        val result = checkpoint(epochMillis).copy(finalized = true)
        commitProvisional()
        finished = result
        return result
    }

    private fun observe() {
        val now = maxOf(lastObserved, monotonicNowMillis())
        if (foreground && screenOn && !idle) {
            provisionalMillis = saturatedAdd(provisionalMillis, positiveDifference(now, lastObserved))
            if (positiveDifference(now, lastActivity) >= inactivityTimeoutMillis) {
                provisionalMillis = 0
                idle = true
            }
        }
        lastObserved = now
    }

    private fun commitProvisional() {
        committedMillis = saturatedAdd(committedMillis, provisionalMillis)
        provisionalMillis = 0
    }

    private fun positiveDifference(after: Long, before: Long): Long =
        if (after < before) 0 else if (before < 0 && after > Long.MAX_VALUE + before) Long.MAX_VALUE else after - before

    private fun saturatedAdd(first: Long, second: Long): Long =
        if (second > Long.MAX_VALUE - first) Long.MAX_VALUE else first + second
}
