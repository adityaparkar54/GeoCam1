package com.parkar.geocam

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import android.telephony.*
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.Executors

/** Everything known at the exact moment of a snapshot (shutter press). */
data class Snap(
    val loc: Location?,
    val address: String?,
    val lastKnown: Boolean,
    val online: Boolean,
    val cell: String,
    val time: Long
)

class GeoEngine(private val ctx: Context) {

    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
    private val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val io = Executors.newSingleThreadExecutor()

    @Volatile private var loc: Location? = null
    @Volatile private var address: String? = null
    @Volatile private var addrLoc: Location? = null
    @Volatile private var busy = false
    private var started = false

    private val listener = LocationListener { n ->
        if (better(n, loc)) {
            loc = n
            refreshAddress(n)
        }
    }

    private fun hasPerm() = listOf(
        Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
    ).any { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }

    /** Is the phone's Location switch ON? */
    fun servicesOn(): Boolean = try {
        androidx.core.location.LocationManagerCompat.isLocationEnabled(lm)
    } catch (_: Exception) { true }

    @SuppressLint("MissingPermission")
    fun start() {
        if (started || !hasPerm()) return
        started = true
        // last known fix from any provider (works even if the live fix is not ready yet)
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            try { lm.getLastKnownLocation(p)?.let { if (better(it, loc)) loc = it } } catch (_: Exception) { }
        }
        // live updates from GPS + network
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (lm.isProviderEnabled(p)) lm.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper())
            } catch (_: Exception) { }
        }
        loc?.let { refreshAddress(it) }
    }

    fun stop() {
        if (!started) return
        started = false
        try { lm.removeUpdates(listener) } catch (_: Exception) { }
    }

    /** Standard "best fix" logic: newer wins unless clearly less accurate. */
    private fun better(n: Location, o: Location?): Boolean {
        if (o == null) return true
        val dt = n.time - o.time
        if (dt > 120_000) return true
        if (dt < -120_000) return false
        val da = (n.accuracy - o.accuracy).toInt()
        if (da < 0) return true
        if (dt > 0 && da == 0) return true
        return dt > 0 && da <= 200 && n.provider == o.provider
    }

    fun online(): Boolean {
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    @Suppress("DEPRECATION")
    private fun refreshAddress(l: Location) {
        if (busy || !online() || !Geocoder.isPresent()) return
        val a = addrLoc
        if (a != null && address != null && a.distanceTo(l) < 30f) return
        busy = true
        io.execute {
            try {
                val r = Geocoder(ctx, Locale.getDefault())
                    .getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull()?.getAddressLine(0)
                if (!r.isNullOrBlank()) { address = r; addrLoc = Location(l) }
            } catch (_: Exception) {
            } finally { busy = false }
        }
    }

    private fun Int.v() = if (this == Int.MAX_VALUE || this < 0) "?" else toString()
    private fun Long.v() = if (this == Long.MAX_VALUE || this < 0) "?" else toString()

    /** Serving cell tower: operator, tech, MCC-MNC, area code, cell id. Works with no internet. */
    @SuppressLint("MissingPermission")
    fun cell(): String {
        val op = try { tm.networkOperatorName.orEmpty() } catch (_: Exception) { "" }
        val list: List<CellInfo> = try { tm.allCellInfo ?: emptyList() } catch (_: Exception) { emptyList() }
        val c = list.firstOrNull { it.isRegistered } ?: list.firstOrNull()
        val d = when (c) {
            is CellInfoLte -> c.cellIdentity.let { "LTE ${it.mccString}-${it.mncString} TAC ${it.tac.v()} CID ${it.ci.v()}" }
            is CellInfoNr -> (c.cellIdentity as? CellIdentityNr)?.let { "5G ${it.mccString}-${it.mncString} TAC ${it.tac.v()} NCI ${it.nci.v()}" }
            is CellInfoWcdma -> c.cellIdentity.let { "3G ${it.mccString}-${it.mncString} LAC ${it.lac.v()} CID ${it.cid.v()}" }
            is CellInfoGsm -> c.cellIdentity.let { "2G ${it.mccString}-${it.mncString} LAC ${it.lac.v()} CID ${it.cid.v()}" }
            else -> null
        }
        return listOfNotNull(op.ifBlank { null }, d).joinToString(" ").ifBlank { "N/A" }
    }

    fun snapshot(): Snap {
        val l = loc
        val a = addrLoc
        val addr = if (l != null && a != null && address != null && a.distanceTo(l) < 150f) address else null
        val on = online()
        return Snap(l?.let { Location(it) }, addr, !on, on, cell(), System.currentTimeMillis())
    }
}
