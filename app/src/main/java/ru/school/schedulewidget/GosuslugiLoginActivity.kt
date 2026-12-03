package ru.school.schedulewidget

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import ru.school.schedulewidget.databinding.ActivityGosuslugiBinding
import kotlin.coroutines.resume

/**
 * Opens the diary site and lets the user sign in through Gosuslugi.
 *
 * The site redirects to `irtech://...?pincode=...` after a successful login.
 * The pincode is exchanged for the same access/refresh tokens the official
 * mobile app uses, so the widget can refresh the schedule without asking for
 * a password again.
 */
class GosuslugiLoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityGosuslugiBinding
    private lateinit var host: String
    private val store by lazy { ScheduleStore(this) }
    private val client = MobileDiaryClient()
    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGosuslugiBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val rawHost = intent.getStringExtra(EXTRA_HOST)?.trim().orEmpty()
        if (rawHost.isBlank()) {
            finish()
            return
        }
        host = try {
            NetSchoolClient.normalizeHost(rawHost)
        } catch (e: Exception) {
            finish()
            return
        }

        binding.closeButton.setOnClickListener { finish() }
        setupWebView()
        binding.webView.loadUrl("$host/authorize/login?mobile")

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (binding.webView.canGoBack()) {
                        binding.webView.goBack()
                    } else {
                        finish()
                    }
                }
            }
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(binding.webView, true)

        with(binding.webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = true
            javaScriptCanOpenWindowsAutomatically = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        binding.webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest
            ): Boolean = handleUri(request.url)

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                handleUri(Uri.parse(url))
        }
    }

    private fun handleUri(uri: Uri): Boolean {
        val isIrtech = uri.scheme?.equals("irtech", ignoreCase = true) == true
        val isWeb = uri.scheme?.equals("http", ignoreCase = true) == true ||
            uri.scheme?.equals("https", ignoreCase = true) == true
        if (!isIrtech && isWeb) return false

        val pincode = uri.getQueryParameter("pincode")?.toIntOrNull()
            ?: Regex("[?&]pincode=(\\d+)")
                .find(uri.toString())
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()

        if (pincode == null) return isIrtech
        loginWithPincode(pincode)
        return true
    }

    private fun loginWithPincode(pincode: Int) {
        if (handled) return
        handled = true
        showProgress(R.string.gosuslugi_exchanging)

        lifecycleScope.launch {
            try {
                val tokens = client.exchangePincode(pincode)
                val users = client.getUsers(host, tokens.accessToken)
                val chosen = if (users.size == 1) users.first() else chooseUser(users)
                if (chosen == null) {
                    handled = false
                    hideProgress()
                    binding.webView.loadUrl("$host/authorize/login?mobile")
                    return@launch
                }

                val session = MobileSession(
                    host = host,
                    accessToken = tokens.accessToken,
                    refreshToken = tokens.refreshToken,
                    expiresAt = System.currentTimeMillis() + tokens.expiresInSeconds * 1000L,
                    studentId = chosen.id,
                    studentName = chosen.name
                )
                withContext(Dispatchers.IO) {
                    store.saveMobileSession(session)
                }
                // Keep the site and ESIA cookies on disk. If the mobile token
                // ever expires for good, the next sign-in can reuse them and
                // often completes without asking for the Gosuslugi password.
                CookieManager.getInstance().flush()
                store.saveError(null)
                store.setRefreshing(true)
                ScheduleWidgetProvider.updateAll(this@GosuslugiLoginActivity)
                SyncWorker.schedulePeriodic(this@GosuslugiLoginActivity)
                SyncWorker.enqueueNow(this@GosuslugiLoginActivity)
                setResult(RESULT_OK)
                finish()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handled = false
                hideProgress()
                showError(Errors.message(e))
            }
        }
    }

    private suspend fun chooseUser(users: List<MobileUser>): MobileUser? =
        suspendCancellableCoroutine { continuation ->
            val dialog = MaterialAlertDialogBuilder(this)
                .setTitle(R.string.choose_student)
                .setItems(users.map { it.name }.toTypedArray()) { _, which ->
                    if (continuation.isActive) continuation.resume(users[which])
                }
                .setNegativeButton(R.string.close) { _, _ ->
                    if (continuation.isActive) continuation.resume(null)
                }
                .setOnCancelListener {
                    if (continuation.isActive) continuation.resume(null)
                }
                .create()
            dialog.show()
            continuation.invokeOnCancellation { dialog.dismiss() }
        }

    private fun showProgress(@StringRes text: Int) {
        binding.progressText.setText(text)
        binding.progressPanel.visibility = View.VISIBLE
        binding.webView.visibility = View.INVISIBLE
    }

    private fun hideProgress() {
        binding.progressPanel.visibility = View.GONE
        binding.webView.visibility = View.VISIBLE
    }

    private fun showError(message: String) {
        if (isFinishing) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.gosuslugi_login_title)
            .setMessage(getString(R.string.gosuslugi_error, message))
            .setPositiveButton(R.string.gosuslugi_retry) { _, _ ->
                handled = false
                hideProgress()
                binding.webView.loadUrl("$host/authorize/login?mobile")
            }
            .setNegativeButton(R.string.close) { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        if (::binding.isInitialized) {
            binding.webView.stopLoading()
            binding.webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_HOST = "extra_host"
    }
}
