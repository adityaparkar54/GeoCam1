package com.parkar.geocam

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.OrientationEventListener
import android.view.Surface
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private lateinit var preview: PreviewView
    private lateinit var info: TextView
    private lateinit var status: TextView
    private lateinit var shutter: View
    private lateinit var gridView: View
    private lateinit var flashBtn: ImageButton
    private lateinit var geo: GeoEngine

    private var capture: ImageCapture? = null
    private var lens = CameraSelector.DEFAULT_BACK_CAMERA
    private var flashMode = ImageCapture.FLASH_MODE_OFF
    private var gridOn = false
    private val worker = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            val s = geo.snapshot()
            info.text = Stamp.lines(s).joinToString("\n")
            status.text = statusText(s)
            ui.postDelayed(this, 1000)
        }
    }

    private fun statusText(s: Snap): String {
        val net = if (s.online) "ONLINE" else "OFFLINE"
        if (!geo.servicesOn()) return "LOCATION OFF - TAP TO ENABLE  \u2022  $net"
        val l = s.loc ?: return (if (s.cell != "N/A") "NO FIX \u2022 TOWER ID ONLY" else "SEARCHING LOCATION...") + "  \u2022  $net"
        val src = when (l.provider) {
            "gps" -> "GPS"
            "network" -> "NETWORK"
            "passive" -> "LAST KNOWN"
            else -> (l.provider ?: "?").uppercase(Locale.US)
        }
        return "$src \u00B1${Math.round(l.accuracy)} m  \u2022  $net"
    }

    private val orient by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                capture?.targetRotation = when (o) {
                    in 45..134 -> Surface.ROTATION_270
                    in 135..224 -> Surface.ROTATION_180
                    in 225..314 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
            }
        }
    }

    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r[Manifest.permission.CAMERA] == true) startCamera()
        else Toast.makeText(this, "Camera permission needed", Toast.LENGTH_LONG).show()
        geo.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        preview = findViewById(R.id.preview)
        preview.scaleType = PreviewView.ScaleType.FIT_CENTER // what you see = what you get
        info = findViewById(R.id.info)
        status = findViewById(R.id.status)
        shutter = findViewById(R.id.shutter)
        gridView = findViewById(R.id.gridview)
        flashBtn = findViewById(R.id.flash)
        geo = GeoEngine(this)

        shutter.setOnClickListener { shoot() }
        status.setOnClickListener {
            if (!geo.servicesOn()) startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
        findViewById<View>(R.id.flip).setOnClickListener {
            lens = if (lens == CameraSelector.DEFAULT_BACK_CAMERA)
                CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            startCamera()
        }
        findViewById<View>(R.id.grid).setOnClickListener {
            gridOn = !gridOn
            gridView.visibility = if (gridOn) View.VISIBLE else View.GONE
        }
        flashBtn.setOnClickListener {
            flashMode = when (flashMode) {
                ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
                ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                else -> ImageCapture.FLASH_MODE_OFF
            }
            capture?.flashMode = flashMode
            flashBtn.setImageResource(
                when (flashMode) {
                    ImageCapture.FLASH_MODE_AUTO -> R.drawable.ic_flash_auto
                    ImageCapture.FLASH_MODE_ON -> R.drawable.ic_flash_on
                    else -> R.drawable.ic_flash_off
                }
            )
        }
        findViewById<View>(R.id.gallery).setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
            } catch (_: Exception) {
                Toast.makeText(this, "Photos are in Pictures/GeoCam", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<View>(R.id.about).setOnClickListener { showAbout() }

        perms.launch(
            arrayOf(
                Manifest.permission.CAMERA,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        )
    }

    private fun showAbout() {
        AlertDialog.Builder(this)
            .setTitle(R.string.about_title)
            .setMessage(R.string.about_body)
            .setPositiveButton("Close", null)
            .setNeutralButton("Email developer") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:Aditya.parkar.54@gmail.com")))
                } catch (_: Exception) { }
            }
            .show()
    }

    override fun onResume() {
        super.onResume()
        geo.start(); ui.post(tick); orient.enable()
    }

    override fun onPause() {
        super.onPause()
        geo.stop(); ui.removeCallbacks(tick); orient.disable()
    }

    private fun startCamera() {
        val f = ProcessCameraProvider.getInstance(this)
        f.addListener({
            try {
                val p = f.get()
                val pv = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                val ic = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setFlashMode(flashMode)
                    .build()
                p.unbindAll()
                p.bindToLifecycle(this, lens, pv, ic)
                capture = ic
            } catch (e: Exception) {
                Toast.makeText(this, "Camera error", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun shoot() {
        val ic = capture ?: return
        val snap = geo.snapshot() // frozen at the moment of press
        val raw = File(cacheDir, "raw.jpg")
        shutter.isEnabled = false
        ic.takePicture(
            ImageCapture.OutputFileOptions.Builder(raw).build(),
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                    worker.execute {
                        val ok = try { Stamper.process(applicationContext, raw, snap); true } catch (e: Exception) { false }
                        runOnUiThread {
                            shutter.isEnabled = true
                            Toast.makeText(
                                this@MainActivity,
                                if (ok) "Saved: Pictures/GeoCam" else "Save failed",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }

                override fun onError(e: ImageCaptureException) {
                    shutter.isEnabled = true
                    Toast.makeText(this@MainActivity, "Capture failed", Toast.LENGTH_SHORT).show()
                }
            }
        )
    }
}
