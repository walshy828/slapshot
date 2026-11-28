package com.slapshot.app.shoot

import kotlin.math.abs

/** A point in normalized image coordinates (0-1) or in net coordinates (0-1 across, 0-1 down). */
data class Pt(val x: Double, val y: Double)

/**
 * The four corners of the net opening as tapped on the video, in normalized image coordinates:
 * top-left, top-right, bottom-right, bottom-left as seen from behind the shooter.
 */
data class NetCorners(val tl: Pt, val tr: Pt, val br: Pt, val bl: Pt) {
    val list get() = listOf(tl, tr, br, bl)

    fun encode(): String = list.joinToString(",") { "%.4f,%.4f".format(java.util.Locale.US, it.x, it.y) }

    fun with(index: Int, p: Pt) = when (index) {
        0 -> copy(tl = p)
        1 -> copy(tr = p)
        2 -> copy(br = p)
        else -> copy(bl = p)
    }

    companion object {
        val DEFAULT = NetCorners(Pt(0.3, 0.35), Pt(0.7, 0.35), Pt(0.7, 0.62), Pt(0.3, 0.62))

        fun decode(s: String?): NetCorners? {
            val v = s?.split(",")?.mapNotNull { it.trim().toDoubleOrNull() } ?: return null
            if (v.size != 8) return null
            return NetCorners(Pt(v[0], v[1]), Pt(v[2], v[3]), Pt(v[4], v[5]), Pt(v[6], v[7]))
        }
    }
}

/** Projective map between the image and the flat face of the net. */
class Homography private constructor(private val h: DoubleArray) {
    fun map(p: Pt): Pt {
        val w = h[6] * p.x + h[7] * p.y + 1
        return Pt((h[0] * p.x + h[1] * p.y + h[2]) / w, (h[3] * p.x + h[4] * p.y + h[5]) / w)
    }

    companion object {
        /** Maps each of [from] onto the matching point of [to]; null if the points are degenerate. */
        fun fit(from: List<Pt>, to: List<Pt>): Homography? {
            require(from.size == 4 && to.size == 4)
            val a = Array(8) { DoubleArray(9) }
            for (i in 0 until 4) {
                val (x, y) = from[i]
                val (u, v) = to[i]
                a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -u * x, -u * y, u)
                a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -v * x, -v * y, v)
            }
            // Gaussian elimination with partial pivoting.
            for (c in 0 until 8) {
                val pivot = (c until 8).maxByOrNull { abs(a[it][c]) }!!
                if (abs(a[pivot][c]) < 1e-12) return null
                a[c] = a[pivot].also { a[pivot] = a[c] }
                for (r in 0 until 8) {
                    if (r == c) continue
                    val f = a[r][c] / a[c][c]
                    for (k in c..8) a[r][k] -= f * a[c][k]
                }
            }
            return Homography(DoubleArray(8) { a[it][8] / a[it][it] })
        }
    }
}

/** Net opening geometry: regulation is 72 in wide by 48 in high. */
class NetModel(val corners: NetCorners, val widthIn: Double = 72.0, val heightIn: Double = 48.0) {
    private val unit = listOf(Pt(0.0, 0.0), Pt(1.0, 0.0), Pt(1.0, 1.0), Pt(0.0, 1.0))
    private val toImage = Homography.fit(unit, corners.list)
    private val toNet = Homography.fit(corners.list, unit)

    val valid get() = toImage != null && toNet != null

    /** Net-face point (0-1 across from the left post, 0-1 down from the crossbar) to image. */
    fun imagePoint(net: Pt): Pt? = toImage?.map(net)

    /** Image point to inches from the top-left corner of the opening. */
    fun netInches(image: Pt): Pt? = toNet?.map(image)?.let { Pt(it.x * widthIn, it.y * heightIn) }

    /** Line segments (in image coordinates) splitting the opening into a 3 × 3 target grid. */
    fun gridLines(): List<Pair<Pt, Pt>> = listOf(1.0 / 3, 2.0 / 3).flatMap { f ->
        listOfNotNull(
            imagePoint(Pt(f, 0.0))?.let { a -> imagePoint(Pt(f, 1.0))?.let { a to it } },
            imagePoint(Pt(0.0, f))?.let { a -> imagePoint(Pt(1.0, f))?.let { a to it } },
        )
    }
}
