package com.example.ticketwatch

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.webkit.WebView
import android.webkit.WebViewClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

// Clicks the date tile that matches the date in the page URL (e.g. .../20261223 -> "WED 23 DEC").
private val DATE_JS = """
(function(){
  var m = location.pathname.match(/(\d{8})/);
  if (!m) return;
  var y = +m[1].slice(0,4), mo = +m[1].slice(4,6), d = +m[1].slice(6,8);
  var dow = ['SUN','MON','TUE','WED','THU','FRI','SAT'][new Date(y, mo-1, d).getDay()];
  var mon = ['JAN','FEB','MAR','APR','MAY','JUN','JUL','AUG','SEP','OCT','NOV','DEC'][mo-1];
  var want = dow + ' ' + d + ' ' + mon, tries = 0;
  var t = setInterval(function(){
    tries++;
    var best = null, els = document.querySelectorAll('div,span,li,a,button');
    for (var i = 0; i < els.length; i++) {
      var s = (els[i].innerText || '').trim().replace(/\s+/g,' ').toUpperCase();
      if (s === want && (!best || els[i].querySelectorAll('*').length < best.querySelectorAll('*').length)) best = els[i];
    }
    if (best) { best.click(); clearInterval(t); }
    else if (tries >= 12) clearInterval(t);
  }, 500);
})()
""".trimIndent()

class WatcherService : Service() {

    companion object {
        const val ACTION_STOP = "com.example.ticketwatch.STOP"
        const val PREFS = "cfg"
        const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    }

    private val handler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var running = false
    private var wakeLock: PowerManager.WakeLock? = null
    private val alertsSent = HashMap<String, Int>()
    private val queue = ArrayDeque<Pair<String, String>>()
    private var token = 0
    private var extracting = false
    private var current: Pair<String, String>? = null
    private var timeout: Runnable? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            setStatus("Stopped")
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundNow()
        if (!running) {
            running = true
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ticketwatch:lock").apply { acquire() }
            setupWebView()
            handler.post { startCycle() }
        }
        return START_STICKY
    }

    private fun startForegroundNow() {
        Notifier.ensureChannels(this)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, Notifier.CH_WATCH)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("Watching for tickets")
            .setContentText("Tap to open Ticket Watcher")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
    }

    private fun setupWebView() {
        val wv = WebView(applicationContext)
        wv.settings.javaScriptEnabled = true
        wv.settings.domStorageEnabled = true
        wv.settings.userAgentString = DESKTOP_UA
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                val myToken = token
                if (current == null || extracting) return
                extracting = true
                // select the date from the URL (the site defaults to the first date otherwise)
                view?.evaluateJavascript(DATE_JS, null)
                // give client-side rendering a few seconds
                handler.postDelayed({
                    if (myToken == token) extractText()
                }, 8000)
            }
        }
        webView = wv
    }

    private fun prefs() = getSharedPreferences(PREFS, MODE_PRIVATE)

    private fun startCycle() {
        if (!running) return
        queue.clear()
        val p = prefs()
        p.getString("bms", "")?.trim()?.takeIf { it.isNotEmpty() }?.let { queue.add("BookMyShow" to it) }
        p.getString("district", "")?.trim()?.takeIf { it.isNotEmpty() }?.let { queue.add("District" to it) }
        processNext()
    }

    private fun processNext() {
        if (!running) return
        val item = queue.removeFirstOrNull()
        if (item == null) {
            current = null
            val secs = (prefs().getInt("interval", 60)).coerceAtLeast(30)
            val jitter = Random.nextInt(-5, 6)
            handler.postDelayed({ startCycle() }, (secs + jitter) * 1000L)
            return
        }
        current = item
        extracting = false
        token++
        val myToken = token
        timeout = Runnable {
            if (myToken == token) finishItem(item, "error", "timed out loading page")
        }
        handler.postDelayed(timeout!!, 45000)
        webView?.loadUrl(item.second)
    }

    private fun extractText() {
        val item = current ?: return
        webView?.evaluateJavascript("(function(){return document.body ? document.body.innerText : ''})()") { raw ->
            // evaluateJavascript returns a JSON string literal: decode it so \/ and \n become real characters
            val decoded = try {
                (org.json.JSONTokener(raw ?: "\"\"").nextValue() as? String) ?: ""
            } catch (e: Exception) {
                raw ?: ""
            }
            // lowercase and collapse all whitespace/newlines into single spaces
            val low = decoded.lowercase().replace(Regex("\\s+"), " ")
            val venue = (prefs().getString("venue", "prasads") ?: "prasads").lowercase().trim()
            val fmt = (prefs().getString("format", "pcx") ?: "pcx").lowercase().trim()
            when {
                low.length < 300 || listOf("access denied", "captcha", "verify you are human").any { low.contains(it) } ->
                    finishItem(item, "blocked", "page looks blocked or empty")
                venue.isNotEmpty() && low.contains(venue) -> {
                    val f = if (fmt.isNotEmpty() && low.contains(fmt)) " + ${fmt.uppercase()}" else ""
                    finishItem(item, "OPEN", "venue found$f")
                }
                else -> {
                    // diagnostics: show what the app actually saw around "3d/" and "pcx"
                    val a = low.indexOf("3d/")
                    val b = low.indexOf("pcx")
                    val sa = if (a >= 0) low.substring(maxOf(0, a - 15), minOf(low.length, a + 20)) else "none"
                    val sb = if (b >= 0) low.substring(maxOf(0, b - 15), minOf(low.length, b + 15)) else "none"
                    finishItem(item, "not open", "len=${low.length} dune=${low.contains("dune")} 3d/=[$sa] pcx=[$sb]")
                }
            }
        }
    }

    private fun finishItem(item: Pair<String, String>, status: String, detail: String) {
        timeout?.let { handler.removeCallbacks(it) }
        token++ // invalidate any pending callbacks for this item
        val name = item.first
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        appendStatus("$time  $name: $status ($detail)")

        if (status == "OPEN") {
            val n = (alertsSent[name] ?: 0) + 1
            alertsSent[name] = n
            if (n <= 5) {
                Notifier.alert(
                    this,
                    "🎬 PRASADS TICKETS OPEN!",
                    "$name: Avengers Doomsday - $detail. Tap to book NOW!",
                    item.second
                )
            }
        } else if (status == "blocked" && alertsSent["blocked-$name"] == null) {
            alertsSent["blocked-$name"] = 1
            Notifier.alert(this, "Watcher warning", "$name seems to block the app. Alerts from it may be missed.", null)
        }
        current = null
        processNext()
    }

    private fun appendStatus(line: String) {
        val p = prefs()
        val old = p.getString("log", "") ?: ""
        val lines = (listOf(line) + old.split("\n").filter { it.isNotBlank() }).take(12)
        p.edit().putString("log", lines.joinToString("\n")).apply()
    }

    private fun setStatus(s: String) = appendStatus(s)

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        webView?.destroy()
        webView = null
        try { wakeLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }
}
