package com.example.ticketwatch

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var bms: EditText
    private lateinit var district: EditText
    private lateinit var venue: EditText
    private lateinit var format: EditText
    private lateinit var interval: EditText
    private lateinit var log: TextView
    private val handler = Handler(Looper.getMainLooper())

    private val refresh = object : Runnable {
        override fun run() {
            val l = getSharedPreferences(WatcherService.PREFS, MODE_PRIVATE).getString("log", "") ?: ""
            log.text = if (l.isBlank()) "No checks yet." else l
            handler.postDelayed(this, 2000)
        }
    }

    private fun field(root: LinearLayout, label: String, value: String, number: Boolean = false): EditText {
        root.addView(TextView(this).apply { text = label; setPadding(0, 24, 0, 0) })
        val e = EditText(this).apply {
            setText(value)
            textSize = 13f
            if (number) inputType = InputType.TYPE_CLASS_NUMBER
        }
        root.addView(e)
        return e
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = getSharedPreferences(WatcherService.PREFS, MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 80, 40, 40)
        }
        root.addView(TextView(this).apply { text = "Ticket Watcher"; textSize = 24f })
        root.addView(TextView(this).apply {
            text = "Alerts you when the venue appears on the pages below."
        })

        bms = field(
            root, "BookMyShow URL (open it in browser, pick city+date, paste URL)",
            p.getString("bms", "https://in.bookmyshow.com/buytickets/avengers-doomsday-hyderabad/movie-hyd-ET00439706-MT/20261217")!!
        )
        district = field(
            root, "District URL (optional)",
            p.getString("district", "https://www.district.in/movies/avengers-doomsday-movie-tickets-MV176735")!!
        )
        venue = field(root, "Venue word to look for", p.getString("venue", "prasads")!!)
        format = field(root, "Format word (PCX)", p.getString("format", "pcx")!!)
        interval = field(root, "Check every (seconds, min 30)", p.getInt("interval", 60).toString(), true)

        val start = Button(this).apply { text = "START WATCHING" }
        val stop = Button(this).apply { text = "STOP" }
        val test = Button(this).apply { text = "TEST ALERT" }
        root.addView(start); root.addView(stop); root.addView(test)

        root.addView(TextView(this).apply { text = "Recent checks:"; setPadding(0, 24, 0, 0) })
        log = TextView(this).apply { textSize = 12f }
        root.addView(log)

        start.setOnClickListener {
            p.edit()
                .putString("bms", bms.text.toString())
                .putString("district", district.text.toString())
                .putString("venue", venue.text.toString())
                .putString("format", format.text.toString())
                .putInt("interval", interval.text.toString().toIntOrNull() ?: 60)
                .apply()
            startForegroundService(Intent(this, WatcherService::class.java))
        }
        stop.setOnClickListener {
            startService(Intent(this, WatcherService::class.java).setAction(WatcherService.ACTION_STOP))
        }
        test.setOnClickListener {
            Notifier.alert(this, "Test alert", "If you hear this, alerts work.", null)
        }

        setContentView(ScrollView(this).apply { addView(root) })

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { super.onPause(); handler.removeCallbacks(refresh) }
}
