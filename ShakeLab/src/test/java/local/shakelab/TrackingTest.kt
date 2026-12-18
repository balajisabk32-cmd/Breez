package local.shakelab

import org.junit.Assert.*
import org.junit.Test

class TrackingTest {
    private fun draw(flow:PalmFlow,y:Int) {
        flow.pixels.fill(0)
        for (j in -24..24) for (i in -24..24) {
            val gray=60+((i*i+13*j*j+7*i*j) and 127)
            flow.pixels[(y+j)*flow.width+80+i]=gray*0x010101
        }
    }
    @Test fun fiveHzWithMissingPeaksAndLabelFlips() {
        val flow=PalmFlow(320,240)
        val tracker=Tracking()
        var result=Reading()
        for(i in 0..40) {
            val y=listOf(100,120,140,120)[i%4]
            draw(flow,y)
            val observed=hand("Left",y.toFloat()).copy(side=if(i%7==0 && i>0)"Right" else "Left")
            val before=result.count
            result=tracker.update(if(i%4==2)emptyList() else listOf(observed),null,i*50L,flow)
            if(i%4==2) {
                assertEquals("Recovering",result.state)
                assertEquals(before,result.count)
            }
            assertEquals("Left",result.holder)
            flow.advance()
        }
        assertEquals(10,result.count)
    }
    @Test fun leavingTheFrameCannotConfirmACycle() {
        val tracker=Tracking()
        val flow=PalmFlow(320,240)
        for((i,y) in listOf(100,140,100,140,100,120,140,120,100).withIndex()){
            draw(flow,y)
            val r=tracker.update(if(i<4)listOf(hand("Left",y.toFloat())) else emptyList(),null,i*50L,flow)
            assertEquals(0,r.count)
            flow.advance()
        }
        assertEquals(0,tracker.update(listOf(hand("Left",100f)),null,500L,flow).count)
    }
    @Test fun widespreadChangeAndStaticFramesRejectFlow() {
        val flow=PalmFlow(320,240)
        draw(flow,100)
        flow.advance()
        draw(flow,100)
        assertNull(flow.follow(hand("Left",100f)))
        draw(flow,140)
        flow.pixels.fill(0xeeeeee,320*160)
        assertNull(flow.follow(hand("Left",100f)))
    }
    @Test fun duplicateHandsCountOnce() {
        val tracker=Tracking()
        var result=Reading()
        for(i in 0..8) {
            val h=hand("Left",if(i%2==0)100f else 140f)
            result=tracker.update(listOf(h,h.copy(confidence=.8f)),null,i*100L)
            assertEquals(1,result.hands.size)
        }
        assertEquals(4,result.count)
    }
    private fun hand(side:String,y:Float,conf:Float=.95f):Hand {
        val x=if(side=="Left") 80f else 240f
        val points=MutableList(21){Point(x,y)}
        points[0]=Point(x,y+24)
        points[9]=Point(x,y-24)
        points[5]=Point(x-24,y)
        points[17]=Point(x+24,y)
        return Hand(side,conf,points)
    }
    private fun runSession(side:String, gap:Long=120):Reading {
        val tracker=Tracking()
        var result=Reading()
        for(i in 0..8) {
            val y=if(i%2==0) 100f else 140f
            val hands=listOf(hand("Left", if(side=="Left") y else 120f), hand("Right", if(side=="Right") y else 120f))
            result=tracker.update(if(i%2==0) hands else hands.reversed(), null, gap*i)
        }
        return result
    }
    @Test fun leftAndRightEmptyHands() {
        for(side in listOf("Left","Right")) for(gap in listOf(55L,120L,250L)) {
            val result=runSession(side,gap)
            assertEquals(side,result.holder)
            assertEquals(4,result.count)
        }
    }
    @Test fun stationaryHandEntersFirstWhileOtherShakes() {
        val tracker=Tracking()
        // Stationary Left enters first alone.
        for(i in 0..2) tracker.update(listOf(hand("Left",120f)), null, 100L*i)
        var result=Reading()
        for(i in 0..8) {
            val ry=if(i%2==0) 100f else 140f
            val hands=listOf(hand("Left",120f), hand("Right",ry))
            result=tracker.update(if(i%2==0) hands else hands.reversed(), null, 300L + 120L*i)
        }
        assertEquals("Right", result.holder)
        assertEquals(4, result.count)
    }
    @Test fun stationaryEmptyHands() {
        val tracker=Tracking()
        for(i in 0..15) {
            val jitter=if(i%2==0) 120f else 121.5f
            assertEquals(0, tracker.update(listOf(hand("Left",jitter), hand("Right",jitter)), null, 100L*i).count)
        }
    }
    @Test fun temporaryLossPreservesCount() {
        val tracker=Tracking()
        for(i in 0..8) {
            val y=if(i%2==0) 100f else 140f
            tracker.update(listOf(hand("Left",y)), null, 100L*i)
        }
        assertEquals(4, tracker.update(emptyList(), null, 1500L).count)
        assertEquals(4, tracker.update(listOf(hand("Left", 180f)), null, 1700L).count)
    }
    @Test fun lowConfidenceFiltered() {
        val tracker=Tracking()
        for(i in 0..8) {
            val y=if(i%2==0) 100f else 140f
            assertEquals(0, tracker.update(listOf(hand("Left",y, conf=.2f)), null, 100L*i).count)
        }
    }
}
