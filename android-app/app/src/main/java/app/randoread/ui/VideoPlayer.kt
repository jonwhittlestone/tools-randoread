package app.randoread.ui

import android.os.SystemClock
import android.provider.Settings
import android.view.LayoutInflater
import android.view.OrientationEventListener
import androidx.annotation.OptIn
import app.randoread.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/**
 * The staged video (design doc 05.09.06, D15). Like the web's preload="none",
 * only the poster loads until ▶ is tapped. Then Media3 plays the HLS stream,
 * falling back to the MP4 on a player error, as static/hls-player.js does.
 * The player is released when it leaves the screen and pauses when the app
 * is in the background.
 */
@Composable
fun VideoPlayer(
    hls: String?, mp4: String, poster: String, modifier: Modifier = Modifier, pauseSignal: Int = 0, compact: Boolean = false,
    fullScreen: Boolean = false, onFullScreen: (Boolean) -> Unit = {}, fullScreenNow: () -> Boolean = { fullScreen },
    resumeAt: Int = 0, onPosition: (seconds: Long) -> Unit = {},
) {
    var started by remember(mp4) { mutableStateOf(false) }
    var playing by remember(mp4) { mutableStateOf(false) }
    // 05.11 (D22): in the compact layout a paused video is a strip a third as tall; playing restores it.
    val ratio = if (compact && !playing) 16f / 9f * 3 else 16f / 9f
    // 05.15 (D44): full screen fills whatever it's given instead of keeping 16:9.
    val size = if (fullScreen) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(ratio)
    Box(modifier.then(size).background(Color.Black), contentAlignment = Alignment.Center) {
        if (!started) {
            AsyncImage(poster, "Video thumbnail", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            // 05.16.02 (D52): "▶ 12:37" when there's a saved position to carry on from.
            Text(resumeLabel(resumeAt), Modifier.clickable { started = true }, color = Color.White, fontSize = if (resumeAt > 0) 32.sp else 56.sp)
        } else {
            Player(hls, mp4, pauseSignal, fullScreen, onFullScreen, fullScreenNow, resumeAt, onPosition, onPlaying = { playing = it })
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun Player(
    hls: String?, mp4: String, pauseSignal: Int, fullScreen: Boolean, onFullScreen: (Boolean) -> Unit,
    fullScreenNow: () -> Boolean, resumeAt: Int, onPosition: (seconds: Long) -> Unit, onPlaying: (Boolean) -> Unit,
) {
    val latestOnPosition by rememberUpdatedState(onPosition)
    // 05.16.02 (D51): when to save where the video got to.
    val saver = remember(hls, mp4) { PositionSaver(now = SystemClock::elapsedRealtime, save = { latestOnPosition(it) }) }
    val latestOnFullScreen by rememberUpdatedState(onFullScreen)
    val latestFullScreenNow by rememberUpdatedState(fullScreenNow)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(hls, mp4) {
        ExoPlayer.Builder(context).build().apply {
            var usingHls = hls != null
            // 05.16.02 (D52): start at the saved position (also after falling back to the MP4).
            fun play(url: String, isHls: Boolean) {
                setMediaItem(MediaItem.Builder().setUri(url).apply { if (isHls) setMimeType(MimeTypes.APPLICATION_M3U8) }.build(), resumeAt * 1000L)
                prepare()
                playWhenReady = true
            }
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    onPlaying(isPlaying)
                    // Paused, ended, or the app left (ON_STOP pauses): save now.
                    if (!isPlaying && playbackState != Player.STATE_BUFFERING) saver.paused(currentPosition, ended = playbackState == Player.STATE_ENDED)
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (usingHls) {
                        usingHls = false
                        play(mp4, isHls = false)
                    }
                }
            })
            if (hls != null) play(hls, isHls = true) else play(mp4, isHls = false)
        }
    }
    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.release()
        }
    }
    // 05.16 A (D47–D49): turning the phone while this video plays. The listener
    // reports the phone's angle even while the screen is held in landscape.
    DisposableEffect(player) {
        val rule = RotationRule()
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(angle: Int) {
                val autoRotate = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
                when (rule.on(angle, player.isPlaying, latestFullScreenNow(), autoRotate)) {
                    Turn.ENTER -> latestOnFullScreen(true)
                    Turn.LEAVE_AND_PAUSE -> { player.pause(); latestOnFullScreen(false) }
                    Turn.NONE -> {}
                }
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }
    // Every second, let the saver decide whether 10 s have passed while playing.
    LaunchedEffect(player) {
        while (true) {
            delay(1000)
            saver.tick(player.currentPosition, player.isPlaying)
        }
    }
    // Each change of pauseSignal pauses (05.11, D21); the value it started with doesn't.
    val startSignal = remember(player) { pauseSignal }
    LaunchedEffect(player, pauseSignal) { if (pauseSignal != startSignal) player.pause() }
    AndroidView(
        factory = {
            (LayoutInflater.from(it).inflate(R.layout.player_view, null) as PlayerView).apply {
                this.player = player
                // 05.15 (D43): Media3 shows its full-screen button once something listens.
                setFullscreenButtonClickListener { full -> latestOnFullScreen(full) }
            }
        },
        // Keeps the button's icon in step when full screen ends another way (Back, Next).
        update = { it.setFullscreenButtonState(fullScreen) },
        modifier = Modifier.fillMaxSize(),
    )
}
