package local.shakelab

import kotlin.math.*

/** Two reusable ARGB frames. Only search for a translation during a short landmark gap. */
class PalmFlow(val width: Int, val height: Int) {
    private var previous = IntArray(width*height)
    var pixels = IntArray(width*height)
        private set

    fun advance() {
        val old = previous
        previous = pixels
        pixels = old
    }

    private fun green(color: Int) = color ushr 8 and 255

    fun follow(hand: Hand): Hand? {
        val size = hand.size
        val x = hand.palm.x.roundToInt()
        val y = hand.palm.y.roundToInt()
        val radius = (size*.46f).roundToInt()
        if (radius<5 || x !in width/6..width*5/6 || y !in height/6..height*5/6 ||
            x-radius<0 || x+radius>=width || y-radius<0 || y+radius>=height) return null

        // Reject widespread change outside the hand (camera motion or exposure jumps).
        var changed = 0
        var samples = 0
        for (j in 4 until height step 10) for (i in 4 until width step 10) {
            if (abs(i-x)<size && abs(j-y)<size) continue
            val k = j*width+i
            if (abs(green(previous[k])-green(pixels[k]))>24) changed++
            samples++
        }
        if (samples==0 || changed > samples*.28f) return null
        val stride=max(1,radius/4)
        fun error(dx:Int,dy:Int):Float {
            if (x+dx-radius<0 || x+dx+radius>=width || y+dy-radius<0 || y+dy+radius>=height)
                return Float.POSITIVE_INFINITY
            var sum=0
            var n=0
            val offset=dy*width+dx
            for (j in y-radius..y+radius step stride) for (i in x-radius..x+radius step stride) {
                val k=j*width+i
                val a=previous[k]
                val b=pixels[k+offset]
                sum+=abs(green(a)-green(b))+abs((a and 255)-(b and 255))+abs((a ushr 16 and 255)-(b ushr 16 and 255))
                n++
            }
            return sum/(3f*n)
        }
        val stationary=error(0,0)
        if (stationary<6f) return null
        val limit=min((1.55f*size).toInt(),height/3)
        val side=max(1,radius/4)
        var best=stationary
        var dx=0
        var dy=0
        for (v in -limit..limit step 2) for (u in -2*side..2*side step side) {
            val score=error(u,v)
            if (score<best) {
                best=score
                dx=u
                dy=v
            }
        }
        if (abs(dy)<size*.10f || abs(dx)>abs(dy) || best>24f || best>stationary*.72f) return null
        // Repeating textures and uniform patches can have several equally good matches.
        for (v in -limit..limit step 3) {
            if (abs(v-dy)>size*.38f && error(dx,v)<best+2f) return null
        }
        if (y+dy !in height/6..height*5/6) return null
        return hand.copy(points=hand.points.map { Point(it.x+dx,it.y+dy) })
    }
}
