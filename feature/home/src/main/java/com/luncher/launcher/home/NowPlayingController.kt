package com.luncher.launcher.home

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper

internal data class PlayingTrack(val title: String, val artist: String, val artwork: Bitmap?, val playing: Boolean, val toggle: Boolean, val previous: Boolean = false, val next: Boolean = false, val audioPlaying: Boolean = false, val album:String = "", val app:String = "", val position:Long = -1, val duration:Long = -1, val updatedAt:Long = 0, val speed:Float = 0f)

/** Media session access uses Luncher's existing enabled notification listener. Only while Home is visible. */
internal class NowPlayingController(context: Context, private val changed: (PlayingTrack?) -> Unit) {
    private val packages=context.packageManager
    private var appLabel=""
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val component = ComponentName(context, HomeNotificationListener::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val sessions = linkedMapOf<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private var started = false
    private var selected: MediaController? = null
    private var metadataKey: MediaSession.Token? = null
    private var artwork: Bitmap? = null
    private val listener = MediaSessionManager.OnActiveSessionsChangedListener { if (started) update(it.orEmpty()) }

    fun start() {
        if (started || manager == null) return
        started = true
        try {
            manager.addOnActiveSessionsChangedListener(listener, component, handler)
            update(manager.getActiveSessions(component))
        } catch (_: SecurityException) { stop() }
    }
    fun stop() {
        if (started) {
            started = false
            try { manager?.removeOnActiveSessionsChangedListener(listener) } catch (_: SecurityException) {}
        }
        for ((controller, callback) in sessions.values) controller.unregisterCallback(callback)
        sessions.clear()
        selected = null
        metadataKey = null
        artwork = null
        changed(null)
    }
    private fun update(active: List<MediaController>) {
        val tokens = active.map { it.sessionToken }.toSet()
        for (token in sessions.keys.toList()) if (token !in tokens) sessions.remove(token)?.let { (c, cb) -> c.unregisterCallback(cb) }
        for (controller in active) if (controller.sessionToken !in sessions) {
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) { if (started) render() }
                override fun onMetadataChanged(metadata: MediaMetadata?) { if (started) { if (selected?.sessionToken == controller.sessionToken) metadataKey = null; render() } }
                override fun onSessionDestroyed() {
                    sessions.remove(controller.sessionToken)?.let { (c, cb) -> c.unregisterCallback(cb) }
                    if (started) render()
                }
            }
            controller.registerCallback(callback, handler)
            sessions[controller.sessionToken] = controller to callback
        }
        render()
    }
    private fun state(c: MediaController) = c.playbackState?.state ?: PlaybackState.STATE_NONE
    private fun render() {
        try {
            val eligible = sessions.values.map { it.first }.filter {
                state(it) in setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING, PlaybackState.STATE_PAUSED) &&
                    !title(it.metadata).isBlank()
            }
            val c = eligible.firstOrNull { state(it) == PlaybackState.STATE_PLAYING }
                ?: eligible.firstOrNull { state(it) == PlaybackState.STATE_BUFFERING }
                ?: eligible.firstOrNull { it.sessionToken == selected?.sessionToken }
                ?: eligible.firstOrNull()
            selected = c
            if (c == null) { artwork = null; metadataKey = null; changed(null); return }
            val meta = c.metadata
            if (metadataKey == null || metadataKey != c.sessionToken) {
                artwork = smallArtwork(meta)
                appLabel=try { packages.getApplicationLabel(packages.getApplicationInfo(c.packageName,0)).toString() } catch (_:android.content.pm.PackageManager.NameNotFoundException) { c.packageName }
                metadataKey = c.sessionToken
            }
            val state = c.playbackState
            val playing = state?.state in setOf(PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING)
            val actions = state?.actions ?: 0L
            val toggle = actions and (if (playing) PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE else PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE) != 0L
            changed(PlayingTrack(title(meta), meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: "", artwork, playing, toggle, actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L, actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L, state?.state == PlaybackState.STATE_PLAYING,
                meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(), appLabel,
                state?.position ?: -1, if(meta?.containsKey(MediaMetadata.METADATA_KEY_DURATION)==true)meta.getLong(MediaMetadata.METADATA_KEY_DURATION) else -1,
                state?.lastPositionUpdateTime ?: 0, state?.playbackSpeed ?: 0f))
        } catch (_: SecurityException) { stop() }
    }
    fun toggle() {
        val c = selected ?: return
        if (!started) return
        try {
            val state = c.playbackState ?: return
            val playing = state.state == PlaybackState.STATE_PLAYING || state.state == PlaybackState.STATE_BUFFERING
            val required = if (playing) PlaybackState.ACTION_PAUSE else PlaybackState.ACTION_PLAY
            if (state.actions and required != 0L) {
                if (playing) c.transportControls.pause() else c.transportControls.play()
            } else if (state.actions and PlaybackState.ACTION_PLAY_PAUSE != 0L) {
                // Explicit media key goes only to this selected controller, never globally.
                c.dispatchMediaButtonEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
                c.dispatchMediaButtonEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
            }
        } catch (_: SecurityException) { stop() }
    }
    fun previous() = skip(PlaybackState.ACTION_SKIP_TO_PREVIOUS, true)
    fun next() = skip(PlaybackState.ACTION_SKIP_TO_NEXT, false)
    private fun skip(action:Long,previous:Boolean) {
        val c=selected ?: return
        if(!started)return
        try {
            if((c.playbackState?.actions ?: 0L) and action==0L)return
            if(previous)c.transportControls.skipToPrevious() else c.transportControls.skipToNext()
        } catch (_:SecurityException) { stop() }
    }
    private fun title(m: MediaMetadata?) = m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        ?: m?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
    private fun smallArtwork(m: MediaMetadata?): Bitmap? {
        val source = m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: return null
        if (source.width <= 240 && source.height <= 240) return source
        val f = 240f / maxOf(source.width, source.height)
        return Bitmap.createScaledBitmap(source, (source.width*f).toInt().coerceAtLeast(1), (source.height*f).toInt().coerceAtLeast(1), true)
    }
}
