package com.adarsha.kin

import android.app.*
import android.content.*
import android.graphics.Typeface
import android.media.SoundPool
import android.net.Uri
import android.os.*
import android.text.TextUtils
import android.view.*
import android.view.inputmethod.*
import android.webkit.*
import android.widget.*

class MainActivity : Activity() {
  private val tabs = mutableListOf<WebView>()
  private var current = 0
  private lateinit var holder: FrameLayout
  private lateinit var address: EditText
  private lateinit var tabButton: Button
  private val sounds = SoundPool.Builder().setMaxStreams(2).build()
  private var tap = 0
  private var close = 0
  private var done = 0
  private val prefs by lazy { getSharedPreferences("kin", MODE_PRIVATE) }
  private val web get() = tabs[current]

  private val receiver = object : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { play(done); toast("Download finished") }
  }

  override fun onCreate(state: Bundle?) {
    super.onCreate(state)
    tap = sounds.load(this, R.raw.tap, 1)
    close = sounds.load(this, R.raw.close, 1)
    done = sounds.load(this, R.raw.done, 1)
    address = EditText(this).apply {
      hint = "Search or type address"
      setSingleLine()
      textSize = 16f
      typeface = font()
      fontFeatureSettings = "'zero'"
      imeOptions = EditorInfo.IME_ACTION_GO
      setSelectAllOnFocus(true)
      setOnEditorActionListener { v, _, _ ->
        go(text.toString())
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0)
        v.clearFocus()
        true
      }
    }
    holder = FrameLayout(this)
    val bar = LinearLayout(this)
    fun button(label: String, name: String, action: () -> Unit) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
      text = label
      contentDescription = name
      textSize = 20f
      maxLines = 1
      setOnClickListener { play(tap); action() }
      bar.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
    }
    button("\u2190", "Back") { if (web.canGoBack()) web.goBack() }
    button("\u2192", "Forward") { if (web.canGoForward()) web.goForward() }
    button("\u21bb", "Reload") { web.reload() }
    tabButton = button("1", "Tabs") { showTabs() }
    button("\u22ee", "Menu") { showMenu() }
    setContentView(LinearLayout(this).apply {
      orientation = LinearLayout.VERTICAL
      fitsSystemWindows = true
      addView(address, -1, -2)
      addView(holder, LinearLayout.LayoutParams(-1, 0, 1f))
      addView(bar, -1, -2)
    })
    newTab(intent?.dataString)
    registerReceiver(receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), RECEIVER_EXPORTED_FLAG)
  }

  private fun font(): Typeface = if (Build.VERSION.SDK_INT >= 29) resources.getFont(R.font.inter) else Typeface.DEFAULT
  private fun play(id: Int) { sounds.play(id, 0.4f, 0.4f, 1, 0, 1f) }
  private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

  private fun newTab(url: String? = null) {
    val w = WebView(this)
    w.settings.javaScriptEnabled = true
    w.settings.domStorageEnabled = true
    w.settings.allowFileAccess = false
    w.settings.allowContentAccess = false
    w.settings.builtInZoomControls = true
    w.settings.displayZoomControls = false
    w.webViewClient = object : WebViewClient() {
      override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.scheme !in listOf("http", "https")
      override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest) = kinPage(r.url)
      override fun onPageFinished(v: WebView, u: String) {
        if (v === web) address.setText(pretty(u))
        save("history", u)
      }
    }
    w.setDownloadListener { u, agent, disposition, type, _ ->
      if (u.startsWith("http")) {
        val name = URLUtil.guessFileName(u, disposition, type)
        val request = DownloadManager.Request(Uri.parse(u))
          .addRequestHeader("User-Agent", agent)
          .setTitle(name)
          .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
          .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        CookieManager.getInstance().getCookie(u)?.let { request.addRequestHeader("Cookie", it) }
        AlertDialog.Builder(this).setTitle("Download file?").setMessage(name)
          .setPositiveButton("Download") { _, _ -> getSystemService(DownloadManager::class.java).enqueue(request) }
          .setNegativeButton("Cancel", null).show()
      } else toast("This download type isn't supported")
    }
    tabs.add(w)
    show(tabs.size - 1)
    w.loadUrl(url ?: "https://home.kin.invalid/")
  }

  private fun show(i: Int) {
    current = i
    holder.removeAllViews()
    holder.addView(web)
    address.setText(pretty(web.url ?: ""))
    tabButton.text = tabs.size.toString()
  }

  private fun go(input: String) {
    val s = input.trim()
    if (s.isEmpty()) return
    val kin = Regex("^([a-z0-9-]+)['\u2019]kin(/.*)?$").find(s.lowercase())
    web.loadUrl(when {
      kin != null -> "https://${kin.groupValues[1]}.kin.invalid${kin.groupValues[2].ifEmpty { "/" }}"
      s.startsWith("http://") || s.startsWith("https://") -> s
      '.' in s && ' ' !in s -> "https://$s"
      else -> "https://duckduckgo.com/?q=" + Uri.encode(s)
    })
  }

  private fun pretty(url: String): String {
    val u = Uri.parse(url)
    val host = u.host ?: return url
    if (!host.endsWith(".kin.invalid")) return url
    return host.removeSuffix(".kin.invalid") + "'kin" + (u.path ?: "").trimEnd('/')
  }

  // Runs off the main thread. Every name'kin gets its own origin, so sites can't read each other's storage.
  private fun kinPage(url: Uri): WebResourceResponse? {
    val host = url.host ?: return null
    if (!host.endsWith(".kin.invalid")) return null
    val name = host.removeSuffix(".kin.invalid")
    val html = if (name == "home") HOME else if (name == "kin") searchPage(url.getQueryParameter("q")?.trim() ?: "") else try {
      if (!name.matches(Regex("[a-z0-9-]+"))) error("bad name")
      val c = java.net.URL("$API/rest/v1/sites?select=html&name=eq.$name").openConnection() as java.net.HttpURLConnection
      c.connectTimeout = 10000
      c.readTimeout = 10000
      c.setRequestProperty("apikey", KEY)
      val rows = org.json.JSONArray(c.inputStream.bufferedReader().use { it.readText() })
      if (rows.length() == 0) page("No site here yet", "Nobody has published this name.") else rows.getJSONObject(0).getString("html")
    } catch (e: Exception) {
      page("Can't reach this site", "Check your connection and reload.")
    }
    return WebResourceResponse("text/html", "utf-8", html.byteInputStream())
  }

  private fun page(title: String, text: String) =
    "<meta name=viewport content='width=device-width'><body style='font:16px sans-serif;background:#12151c;color:#e6e9f0;padding:32px'><h1>$title</h1><p>$text</p>"

  private fun searchPage(q: String): String {
    val form = "<style>a{color:#8ea2ff}input,button{font:16px sans-serif;padding:12px;border-radius:8px;border:1px solid #3a4152;background:#1b1f29;color:#e6e9f0}button{white-space:nowrap}</style>" +
      "<form action='https://kin.kin.invalid/'><input name=q value=\"${TextUtils.htmlEncode(q)}\" placeholder='Search the Kin internet'> <button>Search</button></form>"
    if (q.isEmpty()) return page("Kin Search", form)
    val results = try {
      val c = java.net.URL("$API/rest/v1/rpc/search_sites").openConnection() as java.net.HttpURLConnection
      c.connectTimeout = 10000
      c.readTimeout = 10000
      c.doOutput = true
      c.setRequestProperty("apikey", KEY)
      c.setRequestProperty("Content-Type", "application/json")
      c.outputStream.use { it.write(org.json.JSONObject().put("q", q).toString().toByteArray()) }
      val rows = org.json.JSONArray(c.inputStream.bufferedReader().use { it.readText() })
      (0 until rows.length()).joinToString("") {
        val row = rows.getJSONObject(it)
        val name = row.getString("name")
        "<p><a href='https://$name.kin.invalid/'>$name'kin</a><br>${TextUtils.htmlEncode(row.getString("snippet"))}</p>"
      }.ifEmpty { "<p>No Kin sites match.</p>" }
    } catch (e: Exception) {
      "<p>Search is unreachable. Check your connection.</p>"
    }
    return page("Kin Search", form + results)
  }

  private val HOME get() = page("home'kin", "Welcome to the Kin internet. Type a name like pizza'kin above, or <a style='color:#8ea2ff' href='https://kin.kin.invalid/'>search with Kin</a>.")
  private val API = "https://myrprofrtvcajuwkkivn.supabase.co"
  private val KEY = "sb_publishable_ERiI9-Q6kBuYdBmRjh-Pog_tu6URUZr"

  private fun list(title: String, items: List<String>, pick: (Int) -> Unit): AlertDialog.Builder {
    val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, items) {
      override fun getView(p: Int, v: View?, g: ViewGroup) = (super.getView(p, v, g) as TextView).apply {
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.MIDDLE
        textSize = 16f
      }
    }
    return AlertDialog.Builder(this).setTitle(title).setAdapter(adapter) { _, i -> pick(i) }
  }

  private fun showTabs() {
    list("Tabs", tabs.map { it.title?.ifEmpty { null } ?: "New tab" }) { show(it) }
      .setPositiveButton("New tab") { _, _ -> newTab() }
      .setNegativeButton("Close this tab") { _, _ ->
        play(close)
        holder.removeAllViews()
        tabs.removeAt(current).destroy()
        if (tabs.isEmpty()) newTab() else show(minOf(current, tabs.size - 1))
      }.show()
  }

  private fun saved(key: String) = prefs.getString(key, "")!!.split("\n").filter { it.isNotEmpty() }
  private fun save(key: String, url: String) {
    val all = (listOf(url) + saved(key).filter { it != url }).take(200)
    prefs.edit().putString(key, all.joinToString("\n")).apply()
  }

  private fun showSaved(title: String, key: String) {
    val items = saved(key)
    list(title, items.map { pretty(it) }) { web.loadUrl(items[it]) }
      .setNegativeButton("Clear") { _, _ -> prefs.edit().remove(key).apply() }
      .show()
  }

  private fun showMenu() {
    list("Kin", listOf("Add bookmark", "Bookmarks", "History")) {
      when (it) {
        0 -> web.url?.let { u -> save("bookmarks", u); toast("Bookmarked") }
        1 -> showSaved("Bookmarks", "bookmarks")
        else -> showSaved("History", "history")
      }
    }.show()
  }

  @Deprecated("Deprecated in Java")
  override fun onBackPressed() { if (web.canGoBack()) web.goBack() else super.onBackPressed() }

  override fun onDestroy() {
    unregisterReceiver(receiver)
    sounds.release()
    holder.removeAllViews()
    tabs.forEach { it.destroy() }
    super.onDestroy()
  }

  private val RECEIVER_EXPORTED_FLAG get() = if (Build.VERSION.SDK_INT >= 33) Context.RECEIVER_EXPORTED else 0
}
