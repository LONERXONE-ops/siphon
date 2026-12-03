package com.lonerxone.siphon.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import com.lonerxone.siphon.data.repository.DownloadRepository
import com.lonerxone.siphon.data.update.UpdateManager
import com.lonerxone.siphon.ui.navigation.SiphonNavHost
import com.lonerxone.siphon.ui.theme.DarkBackground
import com.lonerxone.siphon.ui.theme.SiphonTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var downloadRepository: DownloadRepository
    @Inject lateinit var updateManager: UpdateManager

    private var sharedUrl by mutableStateOf<String?>(null)
    private var mediaSyncJob: Job? = null
    private var mediaObserverRegistered = false

    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            scheduleGallerySync()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        handleIncomingIntent(intent)

        setContent {
            SiphonTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = DarkBackground
                ) {
                    SiphonNavHost(sharedUrl = sharedUrl)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        registerMediaObservers()
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.IO) {
            downloadRepository.pruneMissingCompletedFiles(force = true)
        }
        updateManager.onAppResumed()
    }

    override fun onStop() {
        super.onStop()
        unregisterMediaObservers()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun registerMediaObservers() {
        if (mediaObserverRegistered) return
        val uris = listOf(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        )
        try {
            uris.forEach { uri ->
                contentResolver.registerContentObserver(uri, true, mediaObserver)
            }
            mediaObserverRegistered = true
        } catch (_: Exception) {
        }
    }

    private fun unregisterMediaObservers() {
        if (!mediaObserverRegistered) return
        try {
            contentResolver.unregisterContentObserver(mediaObserver)
        } catch (_: Exception) {
        }
        mediaObserverRegistered = false
        mediaSyncJob?.cancel()
    }

    private fun scheduleGallerySync() {
        mediaSyncJob?.cancel()
        mediaSyncJob = lifecycleScope.launch(Dispatchers.IO) {
            delay(450L)
            downloadRepository.pruneMissingCompletedFiles(force = true)
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                val urlRegex = "https?://\\S+".toRegex()
                val match = urlRegex.find(text)
                sharedUrl = match?.value ?: text.trim()
            }
        }
    }
}
