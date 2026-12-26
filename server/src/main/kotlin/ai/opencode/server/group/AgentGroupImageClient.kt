package ai.opencode.server.group

import ai.opencode.core.dependencies.AppContext
import ai.opencode.core.dependencies.DependencyKey
import ai.opencode.core.dependencies.dependency
import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.lang.ref.WeakReference

/**
 * Renders web pages in a temporary WebView to take real screenshots and prepares image files
 * for group bubbles and model attachments. All public functions return the saved JPEG path.
 */
class AgentGroupImageClient(
    val captureWebsite: suspend (target: String, groupID: String, directory: String) -> String,
    val importImageFile: suspend (sourcePath: String, groupID: String) -> String,
    val importImageUri: suspend (uriString: String, groupID: String) -> String,
) {
    companion object Key : DependencyKey<AgentGroupImageClient> {
        private val tracker = ForegroundActivityTracker()

        override val liveValue: AgentGroupImageClient by lazy {
            installTracker()
            AgentGroupImageClient(
                captureWebsite = { target, groupID, directory ->
                    capturePage(target, groupID, directory)
                },
                importImageFile = { sourcePath, groupID ->
                    withContext(Dispatchers.IO) {
                        val file = File(sourcePath)
                        require(file.isFile) { "Image file not found: $sourcePath" }
                        val bitmap = decodeSampled(file) ?: throw IllegalArgumentException("Couldn't decode image file")
                        writeScaledJpeg(bitmap, groupID)
                    }
                },
                importImageUri = { uriString, groupID ->
                    withContext(Dispatchers.IO) {
                        val context = dependency(AppContext).applicationContext
                        val uri = Uri.parse(uriString)
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Unsupported image" }
                        val options = BitmapFactory.Options().apply {
                            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_EDGE_PX)
                        }
                        val bitmap = context.contentResolver.openInputStream(uri)?.use {
                            BitmapFactory.decodeStream(it, null, options)
                        } ?: throw IllegalArgumentException("Couldn't read image")
                        writeScaledJpeg(bitmap, groupID)
                    }
                },
            )
        }

        override val testValue: AgentGroupImageClient = AgentGroupImageClient(
            captureWebsite = { _, _, _ -> throw AssertionError("Unimplemented: AgentGroupImageClient.captureWebsite") },
            importImageFile = { _, _ -> throw AssertionError("Unimplemented: AgentGroupImageClient.importImageFile") },
            importImageUri = { _, _ -> throw AssertionError("Unimplemented: AgentGroupImageClient.importImageUri") },
        )

        @Volatile private var trackerInstalled = false

        private fun installTracker() {
            synchronized(this) {
                if (trackerInstalled) return
                val app = dependency(AppContext).applicationContext as Application
                app.registerActivityLifecycleCallbacks(tracker)
                trackerInstalled = true
            }
        }

        private fun imagesDir(groupID: String): File {
            val context = dependency(AppContext).applicationContext
            val safeID = groupID.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "group" }
            return File(File(context.filesDir, "agent-groups"), "$safeID-images").apply { mkdirs() }
        }

        private fun tempOutputFile(groupID: String): File = File(imagesDir(groupID), "${java.util.UUID.randomUUID()}.jpg")

        private suspend fun capturePage(target: String, groupID: String, directory: String): String {
            val loadTarget = resolveLoadTarget(target, directory)
            val bitmap = withContext(Dispatchers.Main) {
                withTimeout(PAGE_TIMEOUT_SECONDS * 1000L) {
                    renderWebView(loadTarget)
                }
            }
            return withContext(Dispatchers.IO) {
                writeScaledJpeg(bitmap, groupID)
            }
        }

        private fun resolveLoadTarget(target: String, directory: String): String {
            val t = target.trim()
            require(t.isNotEmpty()) { "Empty page URL or path" }
            if (t.startsWith("http://") || t.startsWith("https://") || t.startsWith("file://") || t.startsWith("data:text/html")) {
                return t
            }
            val candidate = File(t)
            val resolved = (if (candidate.isAbsolute) candidate else File(directory, t)).canonicalFile
            require(resolved.isFile) { "HTML file not found: $t" }
            return "file://${resolved.absolutePath}"
        }

        private suspend fun renderWebView(url: String): Bitmap = withContext(Dispatchers.Main.immediate) {
            val activity = tracker.activity() ?: throw IllegalStateException("Bring the app to the foreground to take a screenshot")
            val decor = activity.window.decorView as ViewGroup
            val context = android.view.ContextThemeWrapper(activity, android.R.style.Theme_Material_Light_NoActionBar)
            val webView = WebView(context)
            val widthPx = 1080
            val heightPx = 1800
            val finished = CompletableDeferred<Unit>()
            var removed = false
            fun cleanup() {
                if (removed) return
                removed = true
                try { webView.stopLoading() } catch (_: Exception) {}
                try { webView.webViewClient = WebViewClient() } catch (_: Exception) {}
                try { (webView.parent as? ViewGroup)?.removeView(webView) } catch (_: Exception) {}
                try { webView.destroy() } catch (_: Exception) {}
            }
            try {
                webView.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = true
                    allowContentAccess = true
                    builtInZoomControls = false
                    displayZoomControls = false
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    mediaPlaybackRequiresUserGesture = false
                }
                webView.setBackgroundColor(android.graphics.Color.WHITE)
                webView.setLayerType(WebView.LAYER_TYPE_SOFTWARE, null)
                webView.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                        finished.complete(Unit)
                    }
                }
                decor.addView(webView, 0, FrameLayout.LayoutParams(widthPx, heightPx))
                val initialW = android.view.View.MeasureSpec.makeMeasureSpec(widthPx, android.view.View.MeasureSpec.EXACTLY)
                val initialH = android.view.View.MeasureSpec.makeMeasureSpec(heightPx, android.view.View.MeasureSpec.EXACTLY)
                webView.measure(initialW, initialH)
                webView.layout(0, 0, widthPx, heightPx)
                webView.loadUrl(url)
                withTimeoutOrNull(8_000L) { finished.await() }
                delay(1_500L)

                val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                webView.draw(canvas)
                bitmap
            } finally {
                cleanup()
            }
        }

        private fun decodeSampled(file: File): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_EDGE_PX)
            }
            return BitmapFactory.decodeFile(file.absolutePath, options)
        }

        private fun writeScaledJpeg(source: Bitmap, groupID: String): String {
            val maxDim = maxOf(source.width, source.height)
            val scaled = if (maxDim > MAX_EDGE_PX) {
                val factor = MAX_EDGE_PX.toFloat() / maxDim.toFloat()
                val w = (source.width * factor).toInt().coerceAtLeast(1)
                val h = (source.height * factor).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(source, w, h, true)
            } else source
            val out = tempOutputFile(groupID)
            val tmp = File(out.parentFile, ".${out.name}.tmp")
            tmp.outputStream().use { stream ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 86, stream)
                stream.flush()
            }
            java.nio.file.Files.move(
                tmp.toPath(),
                out.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
            if (scaled !== source) source.recycle()
            scaled.recycle()
            return out.absolutePath
        }

        private fun sampleSize(width: Int, height: Int, maxEdge: Int): Int {
            var sample = 1
            var w = width
            var h = height
            while (w / 2 >= maxEdge || h / 2 >= maxEdge) {
                w /= 2
                h /= 2
                sample *= 2
            }
            return sample
        }

        private const val MAX_EDGE_PX = 1600
        private const val PAGE_TIMEOUT_SECONDS = 22L
    }
}

private class ForegroundActivityTracker : Application.ActivityLifecycleCallbacks {
    @Volatile private var resumed: WeakReference<Activity>? = null

    fun activity(): Activity? = resumed?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) {
        resumed = WeakReference(activity)
    }
    override fun onActivityPaused(activity: Activity) {
        if (resumed?.get() === activity) resumed = null
    }
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) {
        if (resumed?.get() === activity) resumed = null
    }
}
