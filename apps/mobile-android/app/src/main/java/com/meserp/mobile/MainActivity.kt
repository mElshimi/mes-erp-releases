package com.meserp.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    companion object {
        private const val PREFS_NAME = "mes_erp_mobile_prefs"
        private const val KEY_REMOTE_URL = "remote_url"
        private const val KEY_LAST_LAN_URL = "last_lan_url"

        private val COLOR_BG = Color.parseColor("#0B0F14")
        private val COLOR_SURFACE = Color.parseColor("#151B23")
        private val COLOR_EMERALD = Color.parseColor("#15803D")
        private val COLOR_EMERALD_BRIGHT = Color.parseColor("#22C55E")
        private val COLOR_TEXT = Color.parseColor("#F8FAFC")
        private val COLOR_MUTED = Color.parseColor("#94A3B8")
    }

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private lateinit var rootLayout: FrameLayout
    private lateinit var webView: WebView
    private lateinit var statusOverlay: LinearLayout
    private lateinit var statusTitle: TextView
    private lateinit var statusSubtitle: TextView
    private lateinit var statusProgress: ProgressBar
    private lateinit var actionButtonsContainer: LinearLayout
    private lateinit var floatingSettingsButton: TextView

    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var activeUrl: String? = null
    private var hasLoadedSuccessfully = false

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val request = pendingWebPermissionRequest
        pendingWebPermissionRequest = null
        if (request != null) {
            if (granted) {
                request.grant(request.resources)
            } else {
                request.deny()
                Toast.makeText(
                    this,
                    "يجب منح صلاحية الكاميرا لتشغيل قارئ الباركود",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback
        filePathCallback = null
        if (callback == null) return@registerForActivityResult

        val uris = if (result.resultCode == Activity.RESULT_OK) {
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        } else {
            null
        }
        callback.onReceiveValue(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        buildUi()
        configureWebView()
        setupBackNavigation()
        startAutoConnect()
    }

    override fun onDestroy() {
        activityScope.cancel()
        webView.destroy()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun buildUi() {
        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(COLOR_BG)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            fitsSystemWindows = true
        }

        // Ensure WebView and native overlay never hide behind Android status/nav bars or soft keyboard
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            WindowInsetsCompat.CONSUMED
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(COLOR_BG)
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        rootLayout.addView(webView)

        statusOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(COLOR_BG)
            setPadding(dp(24), dp(24), dp(24), dp(24))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val logoContainer = FrameLayout(this).apply {
            val size = dp(84)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(COLOR_SURFACE)
                setStroke(dp(1), COLOR_EMERALD)
            }
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val logoImage = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        logoContainer.addView(logoImage)
        statusOverlay.addView(logoContainer)

        val brandBadge = TextView(this).apply {
            text = "MES ERP"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_EMERALD_BRIGHT)
            gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(14)
            layoutParams = lp
        }
        statusOverlay.addView(brandBadge)

        statusProgress = ProgressBar(this).apply {
            val lp = LinearLayout.LayoutParams(dp(44), dp(44))
            lp.topMargin = dp(24)
            layoutParams = lp
        }
        statusOverlay.addView(statusProgress)

        statusTitle = TextView(this).apply {
            text = "جاري البحث عن سيرفر MES ERP على الشبكة..."
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(COLOR_TEXT)
            gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(20)
            layoutParams = lp
        }
        statusOverlay.addView(statusTitle)

        statusSubtitle = TextView(this).apply {
            text = "يتم الاتصال تلقائياً بسيرفر المحل أو برابط الإنترنت المحفوظ"
            textSize = 14f
            setTextColor(COLOR_MUTED)
            gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(10)
            layoutParams = lp
        }
        statusOverlay.addView(statusSubtitle)

        actionButtonsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = dp(28)
            layoutParams = lp
        }

        actionButtonsContainer.addView(
            createStyledButton("إعادة البحث على الشبكة", primary = true) {
                startAutoConnect()
            }
        )

        actionButtonsContainer.addView(
            createStyledButton("إعداد رابط الإنترنت (Cloudflare / Tailscale)", primary = false) {
                showConnectionSettingsDialog()
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
            }
        )

        actionButtonsContainer.addView(
            createStyledButton("إدخال عنوان IP يدوي", primary = false) {
                showManualIpDialog()
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(12)
            }
        )

        statusOverlay.addView(actionButtonsContainer)
        rootLayout.addView(statusOverlay)

        // Small unobtrusive corner gear button so user can always switch between LAN & Remote URL
        floatingSettingsButton = TextView(this).apply {
            text = "⚙"
            textSize = 16f
            setTextColor(COLOR_TEXT)
            gravity = Gravity.CENTER
            alpha = 0.55f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_SURFACE)
                setStroke(dp(1), COLOR_EMERALD)
            }
            val lp = FrameLayout.LayoutParams(dp(40), dp(40))
            lp.gravity = Gravity.BOTTOM or Gravity.START
            lp.marginStart = dp(12)
            lp.bottomMargin = dp(12)
            layoutParams = lp
            setOnClickListener { showConnectionSettingsDialog() }
        }
        rootLayout.addView(floatingSettingsButton)

        setContentView(rootLayout)
    }

    private fun createStyledButton(label: String, primary: Boolean, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 15f
            isAllCaps = false
            setTextColor(COLOR_TEXT)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(if (primary) COLOR_EMERALD else COLOR_SURFACE)
                if (!primary) {
                    setStroke(dp(1), COLOR_EMERALD)
                }
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (!url.isNullOrBlank() && url != "about:blank") {
                    hasLoadedSuccessfully = true
                    statusOverlay.visibility = View.GONE
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    val description = error?.description?.toString().orEmpty()
                    showOfflineState(
                        "تعذر الاتصال بسيرفر MES ERP",
                        "تأكد من أن جهاز السيرفر يعمل أو استخدم رابط الإنترنت المحفوظ.\n$description"
                    )
                }
            }

            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(
                view: WebView?,
                handler: SslErrorHandler?,
                error: SslError?
            ) {
                val urlStr = error?.url
                val host = try {
                    Uri.parse(urlStr).host
                } catch (_: Exception) {
                    null
                }
                // Accept local self-signed Caddy certificate ONLY on private LAN IPs / *.local
                if (ServerDiscovery.isPrivateLanHost(host)) {
                    handler?.proceed()
                } else {
                    handler?.cancel()
                    showOfflineState(
                        "شهادة الأمان غير صالحة",
                        "تم رفض الاتصال بالرابط الخارجي لعدم صحة شهادة SSL."
                    )
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val wantsCamera = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                if (!wantsCamera) {
                    request.grant(request.resources)
                    return
                }

                val granted = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED

                if (granted) {
                    request.grant(request.resources)
                } else {
                    pendingWebPermissionRequest = request
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
            }

            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                return try {
                    val intent: Intent = fileChooserParams?.createIntent()
                        ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                        }
                    fileChooserLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    filePathCallback = null
                    false
                }
            }
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    finish()
                }
            }
        })
    }

    private fun startAutoConnect() {
        hasLoadedSuccessfully = false
        showLoadingState(
            "جاري البحث عن سيرفر MES ERP على الشبكة...",
            "يتم فحص الشبكة المحلية تلقائياً (UDP 45353)"
        )

        activityScope.launch {
            val discovered = ServerDiscovery.discoverLanServer(this@MainActivity)
            if (discovered != null) {
                saveLastLanUrl(discovered.httpsUrl)
                openServerUrl(discovered.httpsUrl, "تم العثور على السيرفر المحلي (${discovered.ip})")
                return@launch
            }

            val remoteUrl = getSavedRemoteUrl()
            if (!remoteUrl.isNullOrBlank()) {
                openServerUrl(remoteUrl, "جاري الاتصال عبر رابط الإنترنت المحفوظ...")
                return@launch
            }

            showOfflineState(
                "لم يتم العثور على سيرفر MES ERP على الشبكة",
                "تأكد من اتصالك بنفس شبكة Wi-Fi الخاصة بالمحل، أو قم بإضافة رابط الإنترنت (Cloudflare / Tailscale) للعمل من الخارج."
            )
        }
    }

    private fun openServerUrl(url: String, subtitle: String) {
        val normalized = normalizeUrl(url)
        activeUrl = normalized
        showLoadingState("جاري فتح النظام...", subtitle)
        webView.loadUrl(normalized)
    }

    private fun showLoadingState(title: String, subtitle: String) {
        statusOverlay.visibility = View.VISIBLE
        statusProgress.visibility = View.VISIBLE
        actionButtonsContainer.visibility = View.GONE
        statusTitle.text = title
        statusSubtitle.text = subtitle
    }

    private fun showOfflineState(title: String, subtitle: String) {
        statusOverlay.visibility = View.VISIBLE
        statusProgress.visibility = View.GONE
        actionButtonsContainer.visibility = View.VISIBLE
        statusTitle.text = title
        statusSubtitle.text = subtitle
    }

    private fun showConnectionSettingsDialog() {
        val currentRemote = getSavedRemoteUrl().orEmpty()
        val currentActive = activeUrl ?: "غير متصل حالياً"

        val items = arrayOf(
            "إعادة البحث التلقائي على شبكة المحل (LAN)",
            "إعداد رابط الإنترنت (Cloudflare / Tailscale)",
            "إدخال عنوان IP محلي يدوياً",
            "تحديث الصفحة الحالية"
        )

        AlertDialog.Builder(this)
            .setTitle("إعدادات اتصال MES ERP")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> startAutoConnect()
                    1 -> showRemoteUrlInputDialog(currentRemote)
                    2 -> showManualIpDialog()
                    3 -> {
                        if (!activeUrl.isNullOrBlank()) {
                            webView.reload()
                        } else {
                            startAutoConnect()
                        }
                    }
                }
            }
            .setNegativeButton("إغلاق", null)
            .setNeutralButton("الحالة") { _, _ ->
                Toast.makeText(
                    this,
                    "الرابط الحالي: $currentActive",
                    Toast.LENGTH_LONG
                ).show()
            }
            .show()
    }

    private fun showRemoteUrlInputDialog(currentRemote: String) {
        val input = EditText(this).apply {
            hint = "https://erp.yourdomain.com"
            setText(currentRemote)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        AlertDialog.Builder(this)
            .setTitle("رابط الإنترنت (خارج المحل)")
            .setMessage("عند عدم توفر شبكة المحل، سيتصل التطبيق تلقائياً بهذا الرابط (Cloudflare Tunnel أو Tailscale). اتركه فارغاً لإلغائه.")
            .setView(input)
            .setPositiveButton("حفظ واتصال") { _, _ ->
                val value = input.text.toString().trim()
                saveRemoteUrl(value)
                if (value.isNotBlank()) {
                    openServerUrl(value, "جاري الاتصال برابط الإنترنت...")
                } else {
                    Toast.makeText(this, "تم مسح رابط الإنترنت", Toast.LENGTH_SHORT).show()
                    startAutoConnect()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showManualIpDialog() {
        val lastLan = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_LAN_URL, "")
            .orEmpty()

        val input = EditText(this).apply {
            hint = "192.168.1.10"
            setText(lastLan)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        AlertDialog.Builder(this)
            .setTitle("إدخال عنوان السيرفر يدوياً")
            .setMessage("أدخل عنوان IP الخاص بجهاز السيرفر (مثال: 192.168.1.10 أو https://192.168.1.10:18443)")
            .setView(input)
            .setPositiveButton("اتصال") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isNotBlank()) {
                    val target = if (raw.startsWith("http://") || raw.startsWith("https://")) {
                        raw
                    } else if (raw.contains(":")) {
                        "https://$raw"
                    } else {
                        "https://$raw:18443"
                    }
                    saveLastLanUrl(target)
                    openServerUrl(target, "جاري الاتصال بالعنوان اليدوي...")
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    private fun getSavedRemoteUrl(): String? {
        return getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_REMOTE_URL, null)
            ?.takeIf { it.isNotBlank() }
    }

    private fun saveRemoteUrl(url: String) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_REMOTE_URL, url)
            .apply()
    }

    private fun saveLastLanUrl(url: String) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_LAN_URL, url)
            .apply()
    }
}
