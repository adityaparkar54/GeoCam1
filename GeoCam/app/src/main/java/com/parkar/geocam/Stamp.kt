package com.parkar.geocam

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One source of truth: the same text shows live on screen and burned into the photo. */
object Stamp {
    const val CREDIT = "GeoCam | Aditya Parkar"

    private fun deg(v: Double, pos: String, neg: String) =
        String.format(Locale.US, "%.6f\u00B0 %s", abs(v), if (v >= 0) pos else neg)

    fun lines(s: Snap): List<String> {
        val l = s.loc
        val addr = when {
            s.address != null -> s.address
            s.online -> "Address: not found"
            else -> "Address: N/A (offline)"
        }
        val pos = if (l == null) "Lat/Lon: no location fix"
        else "Lat ${deg(l.latitude, "N", "S")}  Lon ${deg(l.longitude, "E", "W")}"

        val meta = if (l == null) "Alt N/A  Acc N/A" else {
            val alt = if (l.hasAltitude()) "${l.altitude.roundToInt()} m" else "N/A"
            val age = ((s.time - l.time) / 1000).coerceAtLeast(0)
            val src = (l.provider ?: "?").uppercase(Locale.US)
            "Alt $alt  Acc \u00B1${l.accuracy.roundToInt()} m  Src $src" + if (age > 10) " (${age}s old)" else ""
        }
        val tower = "Tower: ${s.cell}  Net: ${if (s.online) "ON" else "OFF"}"
        val date = SimpleDateFormat("dd MMM yyyy, hh:mm:ss a z", Locale.getDefault()).format(Date(s.time))
        return listOf(addr, pos, meta, tower, "$date | $CREDIT")
    }
}
