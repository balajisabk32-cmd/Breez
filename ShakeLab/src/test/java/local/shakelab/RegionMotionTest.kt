package local.shakelab

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RegionMotionTest {
    private fun anchor(x:Float,y:Float):Reading {
        val pts=MutableList(21){Point(x,y)}
        pts[5]=Point(x-16,y)
        pts[17]=Point(x+16,y)
        return Reading(hands=listOf(Hand("Right",.99f,pts)))
    }
    @Test fun smallMotionAndNoDuplicateCredit() {
        val region=RegionMotion(240,320)
        val pixels=IntArray(240*320)
        var result=Reading()
        for(i in 0..40) {
            pixels.fill(0)
            val y=if(i%4<2) 94 else 106
            for(j in y-16..y+16) pixels.fill(0xffac8060.toInt(),j*240+80,j*240+121)
            val observed=if(i<2)anchor(100f,100f) else Reading()
            result=region.update(pixels,50L*i+100,observed.copy(count=if(i>=8) i/4 else 0),true)
        }
        assertEquals(10,result.count)
    }
    @Test fun noAnchorOrCameraFlash() {
        for (locked in listOf(false,true)) {
            val region=RegionMotion(240,320)
            val pixels=IntArray(240*320)
            repeat(120){ i->
                pixels.fill(if(i%4<2)0xffac8060.toInt() else 0)
                assertEquals(0,region.update(pixels,50L*i,if(locked)anchor(100f,100f) else Reading(),true).count)
            }
        }
    }
    @Test fun selectedFistAtComfortablePace() {
        val region=RegionMotion(240,320)
        val pixels=IntArray(240*320)
        var result=Reading()
        region.select(Point(100f,100f),100L)
        for (i in 0..60) {
            val y=100+(7*kotlin.math.cos(i*Math.PI/6)).toInt()
            pixels.fill(0)
            for(j in y-14..y+14) pixels.fill(0xffac8060.toInt(),j*240+80,j*240+121)
            result=region.update(pixels,100L+i*40,Reading(),false)
        }
        assertEquals(5,result.count)
    }
    @Test fun pixelReplay() {
        val input=File(System.getenv("SHAKE_REPLAY") ?: "")
        org.junit.Assume.assumeTrue(input.isFile)
        val bytes=ByteArray(240*320*4)
        val pixels=IntArray(240*320)
        val region=RegionMotion(240,320)
        var result=Reading()
        var beforeExit=0
        input.inputStream().buffered().use { stream ->
            var i=0
            while(stream.readNBytes(bytes,0,bytes.size)==bytes.size){
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(pixels)
                val reading=if(i in 146..147)anchor(103f,97f) else Reading()
                result=region.update(pixels,i*1000L/30,reading,true)
                if(i==300) beforeExit=result.count
                if(i%15==0)println("frame $i count ${result.count}")
                i++
            }
        }
        assertTrue(result.count>0)
        assertEquals(beforeExit,result.count)
    }
}
