package local.shakelab

import kotlin.math.*

/**
 * Keep a small history of colour contrast, not camera images. A moving fist
 * alternately covers the two sides of its path. Whole-frame lighting changes
 * affect both sides together and must not form a stroke.
 */
class RegionMotion(private val width:Int, private val height:Int) {
    private val step=5
    private val cols=width/step
    private val rows=height/step
    private class Sample(val grid:FloatArray, var t:Long=0)
    private val history=ArrayDeque<Sample>()
    private var center:Point?=null
    private var scale=0f
    private var lockedAt=0L
    private var lastTurn=0L
    private var trend=0
    private var turns=0
    private var high=0f
    private var low=0f
    private var start=0L
    private var previous:Sample?=null
    private var baseline=0
    private var credited=0
    private var lastActivity=0L
    private var side=""
    private var confirmations=0
    private var proposed:Hand?=null
    private var frequency=0f
    private var proposedAt=0L
    private var lastEvidence=0L

    private fun resetSequence() {
        trend=0
        turns=0
        previous=null
        frequency=0f
    }

    private fun sample(frame:Sample):Int {
        val p=center ?: return 0
        val x=(p.x/step).roundToInt()
        val y=(p.y/step).roundToInt()
        val r=max(2,(scale*.55f/step).roundToInt())
        val extent=min(2*r,min(y,rows-y-1))
        if (extent<r) return 0
        var upper=0f
        var lower=0f
        var n=0
        for (i in max(0,x-r)..min(cols-1,x+r)) for (d in 1..extent) {
            upper+=frame.grid[(y-d)*cols+i]
            lower+=frame.grid[(y+d)*cols+i]
            n++
        }
        upper/=n
        lower/=n
        val t=frame.t
        val prev=previous
        if (prev!=null) {
            var changed=0
            var total=0
            for (j in 0 until rows step 2) for (i in 0 until cols step 2) {
                if (abs(i-x)<=2*r && abs(j-y)<=extent) continue
                val k=j*cols+i
                if (abs(frame.grid[k]-prev.grid[k])>12) changed++
                total++
            }
            if (changed>total*.22 || t-prev.t>210 || t-lastTurn>420) resetSequence()
        }
        if (previous==null) {
            high=upper
            low=lower
            lastTurn=t
            start=t
        }
        previous=frame
        val change=(upper-high)-(lower-low)
        val dir=change.sign.toInt()
        if (dir==trend && trend!=0) {
            high=upper
            low=lower
            return 0
        }
        if (abs(change)<8 || t-lastTurn<55) return 0
        if ((upper-high)*dir<.7f || (low-lower)*dir<.7f) return 0
        if (t-lastTurn>320) {
            resetSequence()
            return 0
        }
        high=upper
        low=lower
        trend=dir
        lastTurn=t
        turns++
        lastEvidence=t
        frequency=500f*turns/(t-start)
        if (turns<4 || turns%2!=0 || frequency !in 1.6f..7f) return 0
        lastActivity=t
        return if(turns==4) 2 else 1
    }

    private var regionCount=0
    private var landmarkBase=0
    private var lastLandmarks=0
    private var lastObservation=0L
    fun select(point:Point,t:Long) {
        resetSequence()
        center=point
        side="Selected"
        scale=min(width,height)*.15f
        lockedAt=t
        lastActivity=0
        lastEvidence=0
        baseline=credited
        landmarkBase=lastLandmarks
        regionCount=0
        history.clear()
    }
    fun update(pixels:IntArray,t:Long,reading:Reading,fresh:Boolean):Reading {
        val frame=if(history.size>=160)history.removeFirst() else Sample(FloatArray(cols*rows))
        frame.t=t
        for(j in 0 until rows) for(i in 0 until cols) {
            val color=pixels[(j*step+2)*width+i*step+2]
            val red=color shr 16 and 255
            val green=color shr 8 and 255
            frame.grid[j*cols+i]=(red-green).coerceIn(-20,30).toFloat()
        }
        history.addLast(frame)
        val newLandmarks=reading.count-lastLandmarks
        lastLandmarks=reading.count
        if(newLandmarks>0) lastObservation=t
        if (center!=null && (t-lockedAt>5500 && t-lastActivity>550 || t-max(lockedAt,lastEvidence)>1600)) {
            center=null
            proposed=null
            confirmations=0
            lastActivity=0
            resetSequence()
            history.clear()
            history.addLast(frame)
        }
        var replayed=false
        if(fresh) {
            val hand=reading.hands.filter { it.confidence>=.65f && it.size>=14f &&
                it.palm.x in width*.12f..width*.88f && it.palm.y in height*.12f..height*.88f }
                .maxByOrNull { it.size }
            if(hand!=null) {
                val prior=proposed
                confirmations=if(prior!=null && t-proposedAt<500 && prior.palm.distance(hand.palm)<hand.size*2.5f) confirmations+1 else 1
                proposed=hand
                proposedAt=t
                val anchor=center
                if(anchor!=null && anchor.distance(hand.palm)<scale*2.5f && hand.side==side) {
                    lockedAt=t
                    center=Point(.85f*anchor.x+.15f*hand.palm.x,.85f*anchor.y+.15f*hand.palm.y)
                }
                if(anchor==null && confirmations>=2) {
                    center=hand.palm
                    side=hand.side
                    scale=hand.size.coerceIn(16f,min(width,height)*.28f)
                    lockedAt=t
                    baseline=credited
                    landmarkBase=reading.count-newLandmarks
                    regionCount=0
                    // Never re-credit an interval already counted by the landmark path.
                    for(old in history) if(old.t>lastObservation && t-old.t<=5000) regionCount+=sample(old)
                    replayed=true
                }
            } else if (t-proposedAt>500 && center==null) confirmations=0
        }
        if(center!=null && !replayed) regionCount+=sample(frame)
        val oldCount=credited
        // Both paths see the same action. Take the larger total over this lock.
        credited=if(center==null) credited+newLandmarks
            else max(credited,baseline+max(regionCount,reading.count-landmarkBase))
        val recovered=credited>oldCount && newLandmarks==0
        val active=center!=null && t-lastActivity in 0..400 && lastActivity>0
        if (center!=null && t-lastActivity>700 && t-lastObservation>700) {
            baseline=credited
            landmarkBase=reading.count
            regionCount=0
        }
        return reading.copy(count=credited,
            regionBox=center?.let { Box(it.x-scale*.55f,it.y-scale,it.x+scale*.55f,it.y+scale) },
            holder=if(active)side else reading.holder,
            hz=if(active)frequency else reading.hz,
            state=if(active)"Shake confirmed" else reading.state,
            reason=when {
                recovered -> "Region estimate +${credited-oldCount} · repeated vertical motion"
                active -> "Tracking vertical motion · $side"
                reading.count>0 && newLandmarks>0 && credited==oldCount -> "Already counted by region"
                center!=null && reading.hands.isEmpty() -> "Following hand region · waiting for reversals"
                else -> reading.reason
            })
    }
}
