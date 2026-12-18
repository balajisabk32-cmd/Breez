package app.breez.ui

import android.Manifest
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceResponse
import android.webkit.WebResourceRequest
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import app.breez.Screen

@Composable
fun ShakeScreen(go: (Screen) -> Unit) = Page("Hand shake test", go, scroll = false) {
    PermissionGate(arrayOf(Manifest.permission.CAMERA), "Allow the camera to track your hand and fingers.") {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            val url = request.url
                            val scripts = setOf("/vendor/vision.js", "/vendor/hand-assets.js")
                            val path = url.path
                            if (url.scheme == "https" && url.host == "appassets.androidplatform.net" && path in scripts) {
                                return WebResourceResponse("application/javascript", "UTF-8", context.assets.open("shake$path"))
                            }
                            return super.shouldInterceptRequest(view, request)
                        }
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onPermissionRequest(request: PermissionRequest) {
                            val camera = PermissionRequest.RESOURCE_VIDEO_CAPTURE
                            if (request.origin.scheme == "https" &&
                                request.origin.host == "appassets.androidplatform.net" &&
                                camera in request.resources
                            ) request.grant(arrayOf(camera)) else request.deny()
                        }
                    }
                    val html = context.assets.open("shake/index.html").bufferedReader().use { it.readText() }
                    loadDataWithBaseURL("https://appassets.androidplatform.net/", html, "text/html", "UTF-8", null)
                }
            },
            onRelease = { it.destroy() },
            update = {}
        )
    }
}


