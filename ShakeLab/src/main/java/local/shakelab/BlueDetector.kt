package local.shakelab

import android.content.Context
import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** Port of Breez's blue-component search and 6x6 BGR linear SVM. */
class BlueDetector(context: Context) {
    private val weights = FloatArray(111)
    private val pixels = IntArray(320*320)
    private val mask = BooleanArray(pixels.size)
    private val queue = IntArray(pixels.size)
    init {
        val bytes = context.assets.open("blue_inhaler.npy").use { it.readBytes() }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.position(10+buffer.getShort(8).toInt())
        buffer.asFloatBuffer().get(weights)
    }
    fun detect(image: Bitmap): Device? {
        val w=image.width
        val h=image.height
        image.getPixels(pixels,0,w,0,0,w,h)
        for (i in 0 until w*h) {
            val c=pixels[i]
            val r=c shr 16 and 255
            val g=c shr 8 and 255
            val b=c and 255
            val range=b-min(r,g)
            mask[i]=b>=45 && b>=max(r,g) && range*255>=66*b &&
                30*(r-g) in -23*range..9*range
        }
        var best: Device?=null
        for (i in 0 until w*h) {
            if (!mask[i]) continue
            var head=0
            var tail=1
            queue[0]=i
            mask[i]=false
            var l=w
            var r=0
            var u=h
            var d=0
            while (head<tail) {
                val p=queue[head++]
                val x=p%w
                val y=p/w
                l=min(l,x)
                r=max(r,x+1)
                u=min(u,y)
                d=max(d,y+1)
                for (row in max(0,y-1)..min(h-1,y+1)) {
                    for (col in max(0,x-1)..min(w-1,x+1)) {
                        val next=row*w+col
                        if (mask[next]) {
                            queue[tail++]=next
                            mask[next]=false
                        }
                    }
                }
            }
            val bw=r-l
            val bh=d-u
            if (min(bw,bh)<6 || max(bw,bh) !in 11..177) continue
            val a=max(0,l-(.26*bw).roundToInt())
            val b=max(0,u-(.16*bh).roundToInt())
            val c=min(w,r+(.26*bw).roundToInt())
            val e=min(h,d+(.16*bh).roundToInt())
            var score=weights[110]+weights[108]*tail/(bw*bh)+weights[109]*min(bw,bh)/max(bw,bh)
            for (gy in 0..5) for (gx in 0..5) {
                val k=3*(gy*6+gx)
                var sum=0f
                var n=0
                for (y in b+gy*(e-b)/6 until b+(gy+1)*(e-b)/6) {
                    for (x in a+gx*(c-a)/6 until a+(gx+1)*(c-a)/6) {
                        val rgb=pixels[y*w+x]
                        sum+=(rgb and 255)*weights[k]+(rgb shr 8 and 255)*weights[k+1]+(rgb shr 16 and 255)*weights[k+2]
                        n++
                    }
                }
                score+=sum/(255*n)
            }
            if (score>(best?.score ?: 0f)) best=Device(Box(a.toFloat(),b.toFloat(),c.toFloat(),e.toFloat()),score)
        }
        return best
    }
}
