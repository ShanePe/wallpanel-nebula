package org.shanetwork.wallpanel_nebula.ui.views

import android.annotation.SuppressLint
import kotlin.jvm.JvmOverloads
import timber.log.Timber
import android.content.Context
import android.view.MotionEvent
import android.view.ViewGroup
import android.content.res.Resources.NotFoundException
import android.util.AttributeSet
import android.view.View
import android.webkit.*

@SuppressLint("SetJavaScriptEnabled")
class CustomWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : WebView(context, attrs, defStyleAttr) {

    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int, @Suppress("UNUSED_PARAMETER") defStyleRes: Int) :
        this(context, attrs, defStyleAttr)

    private var requestDisallow = false
    private val androidInterface: Any = object : Any() {
        @JavascriptInterface
        fun requestScrollEvents() {
            requestDisallow = true
        }
    }

    init {
        val settings = settings
        isVerticalScrollBarEnabled = false
        isFocusable = true
        isFocusableInTouchMode = true
        webChromeClient = WebChromeClient()
        //addJavascriptInterface(androidInterface, "Android")

        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.allowFileAccess = true
        enableLegacyFilePageAccess(settings)
        settings.allowContentAccess = true
        settings.setSupportZoom(true)
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.mediaPlaybackRequiresUserGesture = false

        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
    }

    @Suppress("DEPRECATION")
    private fun enableLegacyFilePageAccess(settings: WebSettings) {
        settings.allowFileAccessFromFileURLs = true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (requestDisallow) {
            requestDisallowInterceptTouchEvent(true)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> requestDisallow = false
        }
        return super.onTouchEvent(event)
    }

    companion object {
        fun getView(context: Context, parent: ViewGroup?): View {
            return try {
                CustomWebView(context)
            } catch (e: NotFoundException) {
                Timber.e(e, "Caught Lollipop WebView error")
                CustomWebView(context.applicationContext)
            }
        }
    }


}