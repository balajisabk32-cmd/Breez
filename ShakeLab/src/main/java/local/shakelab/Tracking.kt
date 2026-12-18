package local.shakelab

import kotlin.math.*

data class Point(val x: Float, val y: Float) {
    fun distance(p: Point) = hypot(x-p.x, y-p.y)
}
data class Box(val left: Float,val top: Float,val right: Float,val bottom: Float) {
    val center get() = Point((left+right)/2,(top+bottom)/2)
}
data class Device(val box: Box,val score: Float)
data class Hand(val side: String,val confidence: Float,val points: List<Point>) {
    val bounds = Box(points.minOf { it.x },points.minOf { it.y },points.maxOf { it.x },points.maxOf { it.y })
    val palm = Point(listOf(0,5,9,13,17).sumOf { points[it].x.toDouble() }.toFloat()/5,
        listOf(0,5,9,13,17).sumOf { points[it].y.toDouble() }.toFloat()/5)
    val size = max(points[0].distance(points[9]),points[5].distance(points[17])).coerceAtLeast(1f)
    fun match(device: Device): Float {
        val center = device.box.center
        val grip = points[4].distance(center)
        val fingers = minOf(grip,points[5].distance(center),points[8].distance(center))
        val cost = (.45f*palm.distance(center)+.35f*fingers+.2f*points[0].distance(center))/size
        return (1-cost/1.6f).coerceIn(0f,1f)
    }
}
data class Reading(
    val hands: List<Hand> = emptyList(), val device: Device? = null,
    val holder: String? = null, val association: Float = 0f,
    val state: String = "Searching", val reason: String = "Camera stopped",
    val count: Int = 0, val speed: Float = 0f, val hz: Float = 0f,
    val fps: Float = 0f, val ms: Float = 0f, val timestamp: Long = 0,
    val inferenceMs: Float = 0f, val regionBox: Box? = null,
    /** Camera breathing module output; null while the module is switched off. */
    val breathing: local.shakelab.breathing.BreathingObservation? = null,
)

// Breez palm-scaled hysteresis, tracking independent per-hand motion without requiring a blue inhaler.
private class Motion {
    var peak: Hand? = null
    var peakTime = 0L
    var previous: Hand? = null
    var lastTime = 0L
    var direction = 0
    var strokes = 0
    var first = 0L
    var lastTurn = 0L
    var hz = 0f
    var speed = 0f
    var excursion = 0f

    fun resetStroke() {
        previous = null
        speed = 0f
        peak = null
        peakTime = 0L
        direction = 0
        strokes = 0
        first = 0L
        lastTurn = 0L
        hz = 0f
        excursion = 0f
    }

    fun sample(hand: Hand, time: Long): Int {
        val y = hand.palm.y
        val size = hand.size
        val old = peak
        val prev = previous
        if (prev != null && time > lastTime) {
            speed = (y-prev.palm.y)*1000/size/max(1L,time-lastTime)
        }
        previous = hand
        lastTime = time
        fun anchor() {
            peak = hand
            peakTime = time
        }
        if (old == null) {
            anchor()
            return 0
        }
        if (strokes > 0 && time - lastTurn > 700L) {
            resetStroke()
            anchor()
            return 0
        }
        val dy = y-old.palm.y
        val sign = dy.sign.toInt()
        if (direction != 0 && sign == direction) {
            excursion += abs(dy)
            anchor()
            return 0
        }
        // A fast return may be sampled well before its peak at 15–20 FPS.
        val fast = abs(speed)>1.5f && time-peakTime<=150L
        val threshold = if (fast) max(.16f*size,.36f*excursion) else max(.16f*size,.55f*excursion)
        if (abs(dy) < threshold) {
            if (direction==0 && (abs(dy)<.04f*size || time-peakTime>650L)) anchor()
            return 0
        }
        val elapsed = time-peakTime
        val wristRatio = if (abs(dy) > 1e-3f) (hand.points[0].y-old.points[0].y)/dy else 0f
        if (elapsed !in 25L..650L || abs(dy)>2.8f*size || abs(hand.palm.x-old.palm.x)>1.2f*abs(dy) ||
            wristRatio !in .15f..2.5f || abs(dy)*1000/elapsed/size < .45f) {
            resetStroke()
            anchor()
            return 0
        }
        direction = sign
        excursion = abs(dy)
        if (strokes==0) first = peakTime
        lastTurn = time
        strokes++
        hz = strokes*500f/max(1L,time-first)
        anchor()
        return when {
            strokes==4 -> 2
            strokes>4 && strokes%2==0 -> 1
            else -> 0
        }
    }
}

private class HandTrack(val id: Int, var hand: Hand, t: Long) {
    val motion = Motion()
    var lastSeen = t
    var active = true
    var shakes = 0
    var sideVotes = 0
    var fastAt = -1000L
    val pending = mutableListOf<Pair<Long,Hand>>()
    var missed = false
    var blocked = false

    fun miss(t:Long, flow:PalmFlow?, others:List<Hand>) {
        active=false
        missed=true
        sideVotes=0
        if (t-lastSeen>=250L) {
            pending.clear()
            motion.resetStroke()
            blocked=true
            return
        }
        if (blocked || flow==null || lastSeen-fastAt>150L || motion.strokes==0) return
        val origin=pending.lastOrNull()?.second ?: hand
        val estimate=flow.follow(origin)
        if (estimate==null || others.any { it.palm.distance(estimate.palm)<estimate.size }) {
            pending.clear()
            blocked=true
        } else pending.add(t to estimate)
    }

    fun accept(observed:Hand,t:Long):Int {
        val scale=max(hand.size,observed.size)
        val continuous=(!missed || t-lastSeen<250L) && t-lastSeen<=350L &&
            abs(observed.palm.x-hand.palm.x)<scale*.95f && observed.size/hand.size in .55f..1.8f
        if (!continuous) {
            motion.resetStroke()
            fastAt=-1000L
        }
        // A short handedness flip must not reassign the physical track.
        sideVotes=if (continuous && observed.side!=hand.side) sideVotes+1 else 0
        val stable=if (sideVotes in 1..2) observed.copy(side=hand.side) else observed
        var added=0
        val end=pending.lastOrNull()?.second
        if (continuous && !blocked && end!=null && end.palm.distance(stable.palm)<1.65f*scale &&
            abs(end.palm.x-stable.palm.x)<.55f*scale && stable.side==hand.side) {
            for ((time,sample) in pending) added+=motion.sample(sample,time)
        }
        pending.clear()
        blocked=false
        missed=false
        hand=stable
        lastSeen=t
        active=true
        added+=motion.sample(stable,t)
        if (abs(motion.speed)>1.5f) fastAt=t
        return added
    }
}

class Tracking {
    private val tracks = mutableListOf<HandTrack>()
    private var nextId = 1
    private var count = 0
    private var confirmedUntil = 0L
    private var activeId: Int? = null

    private fun assignTracks(hands: List<Hand>, t: Long): IntArray {
        val mapping = IntArray(hands.size) { -1 }
        val candidates = mutableListOf<Triple<Int, Int, Float>>()
        for (ti in tracks.indices) {
            val tr = tracks[ti]
            val age = t - tr.lastSeen
            if (age > 5000L) continue
            for (hi in hands.indices) {
                val h = hands[hi]
                val scale = max(tr.hand.size, h.size).coerceAtLeast(16f)
                val dist = tr.hand.palm.distance(h.palm) / scale
                val gate = if (age <= 400L) 3.2f else 2.4f
                if (dist > gate) continue
                val sidePenalty = if (tr.hand.side == h.side) 0f else .32f
                val lateral = abs(tr.hand.palm.x-h.palm.x)/scale
                candidates.add(Triple(ti, hi, dist + lateral + sidePenalty + min(age/500f,1f)))
            }
        }
        candidates.sortBy { it.third }
        val usedT = BooleanArray(tracks.size)
        val usedH = BooleanArray(hands.size)
        for ((ti, hi, _) in candidates) {
            if (usedT[ti] || usedH[hi]) continue
            usedT[ti] = true
            usedH[hi] = true
            mapping[hi] = ti
        }
        return mapping
    }

    fun update(hands: List<Hand>, detection: Device?, t: Long, flow:PalmFlow?=null): Reading {
        val validHands = mutableListOf<Hand>()
        for (h in hands.sortedByDescending { it.confidence }) {
            if (h.confidence >= .45f && validHands.none {
                it.palm.distance(h.palm)<min(h.size,it.size)*.4f
            }) validHands.add(h)
        }
        val device = detection?.takeIf { it.score >= .25f }
        val base = Reading(validHands, device, count = count)
        if (validHands.isEmpty()) {
            tracks.forEach { it.miss(t,flow,validHands) }
            tracks.removeAll { t - it.lastSeen > 5000L }
            val pending=tracks.firstOrNull { it.pending.isNotEmpty() }
            if (pending!=null) return base.copy(state="Recovering",holder=pending.hand.side,
                reason="Motion seen · waiting for hand confirmation",speed=pending.motion.speed,hz=pending.motion.hz)
            return base.copy(state = "Searching", reason = "Show one or both hands to the camera")
        }

        val mapping = assignTracks(validHands, t)
        val matchedTrackIndices = mapping.filter { it >= 0 }.toSet()
        for (ti in tracks.indices) {
            if (ti !in matchedTrackIndices) {
                tracks[ti].miss(t,flow,validHands)
            }
        }

        var addedTotal = 0
        var recovered = 0
        for (hi in validHands.indices) {
            val h = validHands[hi]
            val ti = mapping[hi]
            val tr = if (ti >= 0) {
                tracks[ti]
            } else {
                HandTrack(nextId++, h, t).also { tracks.add(it) }
            }
            val buffered=tr.pending.size
            val added = tr.accept(h,t)
            validHands[hi]=tr.hand
            if (added>0) recovered+=buffered
            if (added > 0) {
                tr.shakes += added
                addedTotal += added
                activeId = tr.id
            }
        }
        tracks.removeAll { !it.active && t - it.lastSeen > 5000L }

        count += addedTotal
        if (addedTotal > 0) confirmedUntil = t + 400

        val activeTracks = tracks.filter { it.active }
        val primary = activeTracks.firstOrNull { it.id == activeId && it.motion.strokes > 0 }
            ?: activeTracks.maxByOrNull { it.motion.strokes * 10f + abs(it.motion.speed) }
        if (primary != null) activeId = primary.id

        val speed = primary?.motion?.speed ?: 0f
        val hz = primary?.motion?.hz ?: 0f
        val maxStrokes = activeTracks.maxOfOrNull { it.motion.strokes } ?: 0
        val state = when {
            t < confirmedUntil -> "Shake confirmed"
            maxStrokes > 0 -> "Shake candidate"
            else -> "Tracking"
        }
        val reason = when {
            addedTotal > 0 -> "Accepted +$addedTotal · ${primary?.hand?.side} · buffered frames $recovered"
            maxStrokes > 0 -> "Waiting for another reversal (${primary?.hand?.side ?: "Hand"})"
            else -> "Empty-hand mode · tracking ${activeTracks.size} hand(s)"
        }
        return base.copy(
            holder = primary?.hand?.side,
            association = if (primary != null) 1f else 0f,
            state = state,
            reason = reason,
            count = count,
            speed = speed,
            hz = hz
        )
    }
}
