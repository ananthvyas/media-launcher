package com.greyhaze.medialauncher

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.cardview.widget.CardView
import androidx.core.app.NotificationManagerCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.greyhaze.medialauncher.apps.AppsDrawerAdapter

/**
 * Fragment to display the home page for media launcher with Now Playing overlay and Live Cricket overlay.
 */
class HomeScreenFragment : Fragment() {
    private var recyclerView: RecyclerView? = null
    private var adapter: RecyclerView.Adapter<*>? = null
    private var layoutManager: RecyclerView.LayoutManager? = null

    // Now Playing views
    private var nowPlayingCard: CardView? = null
    private var nowPlayingContent: View? = null
    private var nowPlayingArt: ImageView? = null
    private var nowPlayingTitle: TextView? = null
    private var nowPlayingArtist: TextView? = null
    private var btnNowPlayingPrev: ImageView? = null
    private var btnNowPlayingRewind: ImageView? = null
    private var btnNowPlayingPlayPause: ImageView? = null
    private var btnNowPlayingFastForward: ImageView? = null
    private var btnNowPlayingNext: ImageView? = null
    private var nowPlayingProgressContainer: View? = null
    private var nowPlayingSeekBar: SeekBar? = null
    private var nowPlayingElapsed: TextView? = null
    private var nowPlayingDuration: TextView? = null

    private val progressHandler = Handler(Looper.getMainLooper())
    private var isUserSeeking = false
    private var currentTrackDurationMs: Long = 0L

    private val progressUpdateRunnable = object : Runnable {
        override fun run() {
            updateProgressBar()
            val state = currentController?.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING) {
                progressHandler.postDelayed(this, 1000L)
            }
        }
    }

    // Permission views
    private var permissionPromptCard: CardView? = null
    private var btnDismissPermission: ImageView? = null

    // Live Cricket views
    private var cricketScoreCard: CardView? = null
    private var cricketScoreTitle: TextView? = null
    private var cricketScoreSubtitle: TextView? = null
    private var cricketWidgetPlayersRow: View? = null
    private var cricketWidgetBatters: TextView? = null
    private var cricketWidgetBowler: TextView? = null
    private var cricketWidgetBallsRow: LinearLayout? = null
    private var latestCricketMatch: CricketMatchScore? = null
    private val cricketPollHandler = Handler(Looper.getMainLooper())
    private var isCricketPolling = false

    private val cricketPollRunnable = object : Runnable {
        override fun run() {
            refreshCricketScoreAsync()
            if (isCricketPolling) {
                cricketPollHandler.postDelayed(this, 60_000L)
            }
        }
    }

    private var mediaSessionManager: MediaSessionManager? = null
    private var notificationListenerComponent: ComponentName? = null
    private var currentController: MediaController? = null
    private var isSessionsListenerRegistered = false

    companion object {
        private const val TAG = "HomeScreenFragment"
        private const val PREFS_NAME = "media_launcher_prefs"
        private const val PREF_DISMISSED_PERMISSION = "dismiss_permission_prompt"
        private const val REWIND_MS = 10_000L
        private const val FAST_FORWARD_MS = 30_000L
    }

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        updateControllers(controllers)
    }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            updateMetadata(metadata)
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            updatePlaybackState(state)
        }

        override fun onSessionDestroyed() {
            refreshActiveSessions()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_home_screen, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        recyclerView = view.findViewById(R.id.appDrawer_recylerView)
        adapter = AppsDrawerAdapter(requireContext())
        layoutManager = GridLayoutManager(context, 2)
        recyclerView?.layoutManager = layoutManager
        recyclerView?.adapter = adapter

        view.findViewById<ImageView>(R.id.settings_button).setOnClickListener {
            context?.startActivity(Intent(Settings.ACTION_SETTINGS))
        }

        // Initialize Now Playing overlay views
        nowPlayingCard = view.findViewById(R.id.now_playing_card)
        nowPlayingContent = view.findViewById(R.id.now_playing_content)
        nowPlayingArt = view.findViewById(R.id.now_playing_art)
        nowPlayingTitle = view.findViewById(R.id.now_playing_title)
        nowPlayingArtist = view.findViewById(R.id.now_playing_artist)
        btnNowPlayingPrev = view.findViewById(R.id.btn_now_playing_prev)
        btnNowPlayingRewind = view.findViewById(R.id.btn_now_playing_rewind)
        btnNowPlayingPlayPause = view.findViewById(R.id.btn_now_playing_play_pause)
        btnNowPlayingFastForward = view.findViewById(R.id.btn_now_playing_fast_forward)
        btnNowPlayingNext = view.findViewById(R.id.btn_now_playing_next)
        nowPlayingProgressContainer = view.findViewById(R.id.now_playing_progress_container)
        nowPlayingSeekBar = view.findViewById(R.id.now_playing_seekbar)
        nowPlayingElapsed = view.findViewById(R.id.now_playing_elapsed)
        nowPlayingDuration = view.findViewById(R.id.now_playing_duration)

        // Initialize Permission prompt views
        permissionPromptCard = view.findViewById(R.id.permission_prompt_card)
        btnDismissPermission = view.findViewById(R.id.btn_dismiss_permission)

        // Initialize Live Cricket score views
        cricketScoreCard = view.findViewById(R.id.cricket_score_card)
        cricketScoreTitle = view.findViewById(R.id.cricket_score_title)
        cricketScoreSubtitle = view.findViewById(R.id.cricket_score_subtitle)
        cricketWidgetPlayersRow = view.findViewById(R.id.cricket_widget_players_row)
        cricketWidgetBatters = view.findViewById(R.id.cricket_widget_batters)
        cricketWidgetBowler = view.findViewById(R.id.cricket_widget_bowler)
        cricketWidgetBallsRow = view.findViewById(R.id.cricket_widget_balls_row)

        notificationListenerComponent = ComponentName(requireContext(), MediaNotificationListenerService::class.java)
        mediaSessionManager = requireContext().getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager

        setupClickListeners()
    }

    private fun setupClickListeners() {
        permissionPromptCard?.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        btnDismissPermission?.setOnClickListener {
            context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ?.edit()
                ?.putBoolean(PREF_DISMISSED_PERMISSION, true)
                ?.apply()
            permissionPromptCard?.visibility = View.GONE
        }

        btnNowPlayingPlayPause?.setOnClickListener {
            val controller = currentController ?: return@setOnClickListener
            val state = controller.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING) {
                controller.transportControls.pause()
            } else {
                controller.transportControls.play()
            }
        }

        btnNowPlayingPrev?.setOnClickListener {
            currentController?.transportControls?.skipToPrevious()
        }

        btnNowPlayingRewind?.setOnClickListener {
            seekRelative(-REWIND_MS)
        }

        btnNowPlayingFastForward?.setOnClickListener {
            seekRelative(FAST_FORWARD_MS)
        }

        btnNowPlayingNext?.setOnClickListener {
            currentController?.transportControls?.skipToNext()
        }

        nowPlayingSeekBar?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && currentTrackDurationMs > 0L) {
                    val targetMs = (progress.toLong() * currentTrackDurationMs) / 1000L
                    nowPlayingElapsed?.text = formatDurationMs(targetMs)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = true
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserSeeking = false
                val bar = seekBar ?: return
                if (currentTrackDurationMs > 0L) {
                    val targetMs = (bar.progress.toLong() * currentTrackDurationMs) / 1000L
                    currentController?.transportControls?.seekTo(targetMs)
                }
                updateProgressBar()
            }
        })

        val openAppListener = View.OnClickListener {
            openNowPlayingApp()
        }
        nowPlayingCard?.setOnClickListener(openAppListener)
        nowPlayingContent?.setOnClickListener(openAppListener)
        nowPlayingArt?.setOnClickListener(openAppListener)
        nowPlayingTitle?.setOnClickListener(openAppListener)
        nowPlayingArtist?.setOnClickListener(openAppListener)

        cricketScoreCard?.setOnClickListener {
            showCricketCommentaryOverlay()
        }
    }

    private fun seekRelative(deltaMs: Long) {
        val controller = currentController ?: return
        val currentPos = computeCurrentPlaybackPositionMs(controller.playbackState)
        val duration = currentTrackDurationMs
        val target = if (duration > 0L) {
            (currentPos + deltaMs).coerceIn(0L, duration)
        } else {
            (currentPos + deltaMs).coerceAtLeast(0L)
        }
        controller.transportControls.seekTo(target)
    }

    private fun computeCurrentPlaybackPositionMs(state: PlaybackState?): Long {
        if (state == null) return 0L
        var position = state.position
        if (position < 0L) return 0L
        if (state.state == PlaybackState.STATE_PLAYING) {
            val timeDelta = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
            if (state.lastPositionUpdateTime > 0L && timeDelta > 0L) {
                val speed = if (state.playbackSpeed > 0f) state.playbackSpeed else 1f
                position += (timeDelta * speed).toLong()
            }
        }
        if (currentTrackDurationMs > 0L) {
            position = position.coerceIn(0L, currentTrackDurationMs)
        }
        return position
    }

    private fun updateProgressBar() {
        val container = nowPlayingProgressContainer ?: return
        val seekBar = nowPlayingSeekBar ?: return
        val elapsedView = nowPlayingElapsed ?: return
        val durationView = nowPlayingDuration ?: return

        val duration = currentTrackDurationMs
        val state = currentController?.playbackState
        if (duration <= 0L || state == null) {
            container.visibility = View.GONE
            return
        }

        container.visibility = View.VISIBLE
        durationView.text = formatDurationMs(duration)

        if (!isUserSeeking) {
            val pos = computeCurrentPlaybackPositionMs(state)
            elapsedView.text = formatDurationMs(pos)
            val progress = ((pos * 1000L) / duration).toInt().coerceIn(0, 1000)
            seekBar.progress = progress
        }
    }

    private fun formatDurationMs(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%d:%02d", minutes, seconds)
        }
    }

    private fun showCricketCommentaryOverlay() {
        val ctx = context ?: return
        val match = latestCricketMatch ?: return

        val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_cricket_commentary, null)
        val titleView = dialogView.findViewById<TextView>(R.id.overlay_match_title)
        val scoreView = dialogView.findViewById<TextView>(R.id.overlay_score_line)
        val statusView = dialogView.findViewById<TextView>(R.id.overlay_status_line)
        val activePlayersView = dialogView.findViewById<TextView>(R.id.overlay_active_players)
        val recentBallsContainer = dialogView.findViewById<LinearLayout>(R.id.overlay_recent_balls_container)
        val commentaryContainer = dialogView.findViewById<LinearLayout>(R.id.overlay_commentary_container)
        val btnRefresh = dialogView.findViewById<TextView>(R.id.btn_overlay_refresh)
        val btnClose = dialogView.findViewById<TextView>(R.id.btn_overlay_close)
        val btnOpenWillow = dialogView.findViewById<View>(R.id.btn_overlay_open_willow)

        scoreView.text = match.scoreLine
        statusView.text = match.statusLine
        activePlayersView.text = "Loading live scorecard & commentary..."
        renderRecentBallsRow(ctx, recentBallsContainer, match.recentBalls)

        val dialog = AlertDialog.Builder(ctx)
            .setView(dialogView)
            .create()

        fun loadDetails() {
            btnRefresh.text = "Loading..."
            Thread {
                val refreshedMatch = CricketScoreFetcher.fetchIndiaLiveMatch() ?: match
                val details = CricketScoreFetcher.fetchMatchDetails(refreshedMatch)
                cricketPollHandler.post {
                    if (!dialog.isShowing) return@post
                    btnRefresh.text = "↻ Refresh"
                    latestCricketMatch = refreshedMatch
                    cricketScoreTitle?.text = refreshedMatch.scoreLine
                    cricketScoreSubtitle?.text = refreshedMatch.statusLine
                    updateWidgetPlayersView(refreshedMatch)
                    cricketWidgetBallsRow?.let { renderRecentBallsRow(ctx, it, refreshedMatch.recentBalls) }

                    if (details != null) {
                        titleView.text = details.matchTitle
                        scoreView.text = details.scoreLine
                        statusView.text = details.statusLine

                        if (details.activePlayersSummary.isNotEmpty()) {
                            activePlayersView.text = details.activePlayersSummary
                            activePlayersView.visibility = View.VISIBLE
                        } else {
                            activePlayersView.text = details.statusLine
                        }

                        renderRecentBallsRow(ctx, recentBallsContainer, details.recentBalls)
                        populateCommentaryItems(ctx, commentaryContainer, details.commentaries)
                    } else {
                        activePlayersView.text = "Unable to load detailed commentary right now."
                    }
                }
            }.start()
        }

        btnRefresh.setOnClickListener {
            loadDetails()
        }

        btnClose.setOnClickListener {
            dialog.dismiss()
        }

        btnOpenWillow.setOnClickListener {
            dialog.dismiss()
            val willowIntent = ctx.packageManager.getLaunchIntentForPackage("tv.willow")
            if (willowIntent != null) {
                willowIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(willowIntent)
            } else {
                Toast.makeText(ctx, "Willow TV is not installed", Toast.LENGTH_SHORT).show()
            }
        }

        dialog.show()
        loadDetails()
    }

    private fun updateWidgetPlayersView(match: CricketMatchScore) {
        val row = cricketWidgetPlayersRow ?: return
        val battersView = cricketWidgetBatters ?: return
        val bowlerView = cricketWidgetBowler ?: return

        if (match.battersLine.isNotEmpty() || match.bowlerLine.isNotEmpty()) {
            battersView.text = match.battersLine
            bowlerView.text = match.bowlerLine
            row.visibility = View.VISIBLE
        } else {
            row.visibility = View.GONE
        }
    }

    private fun renderRecentBallsRow(ctx: Context, container: LinearLayout, balls: List<String>) {
        container.removeAllViews()
        if (balls.isEmpty()) {
            container.visibility = View.GONE
            return
        }
        container.visibility = View.VISIBLE
        val density = ctx.resources.displayMetrics.density

        val labelView = TextView(ctx).apply {
            text = " LAST 6:"
            textSize = 10f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ctx.resources.getColor(R.color.now_playing_subtext, null))
            setPadding(0, 0, (6 * density).toInt(), 0)
        }
        container.addView(labelView)

        for (ball in balls) {
            val (bgColor, textColor) = when {
                ball == "W" -> Color.parseColor("#FF7597") to Color.WHITE
                ball == "4" || ball == "6" -> Color.parseColor("#479396") to Color.WHITE
                ball == "•" -> Color.parseColor("#3A3A3C") to Color.parseColor("#CCCCCC")
                else -> Color.parseColor("#525256") to Color.WHITE
            }

            val sizePx = (20 * density).toInt()
            val chip = TextView(ctx).apply {
                text = ball
                textSize = 10f
                gravity = Gravity.CENTER
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(textColor)
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = (5 * density).toInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(bgColor)
                }
            }
            container.addView(chip)
        }
    }

    private fun populateCommentaryItems(
        ctx: Context,
        container: LinearLayout,
        items: List<CricketCommentaryItem>
    ) {
        container.removeAllViews()
        val density = ctx.resources.displayMetrics.density

        if (items.isEmpty()) {
            val emptyView = TextView(ctx).apply {
                text = "No ball-by-ball commentary available yet."
                textSize = 13f
                setTextColor(ctx.resources.getColor(R.color.now_playing_subtext, null))
            }
            container.addView(emptyView)
            return
        }

        for (item in items) {
            val rowLayout = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, (8 * density).toInt(), 0, (10 * density).toInt())
            }

            val headerRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            if (item.overText.isNotEmpty()) {
                val overView = TextView(ctx).apply {
                    text = item.overText
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(ctx.resources.getColor(R.color.app_text_color, null))
                    setPadding(0, 0, (8 * density).toInt(), 0)
                }
                headerRow.addView(overView)
            }

            val badgeBgColor = when (item.badgeText) {
                "W" -> Color.parseColor("#FF7597")
                "4", "6" -> Color.parseColor("#479396")
                else -> Color.parseColor("#666666")
            }

            val badgeView = TextView(ctx).apply {
                text = item.badgeText
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding((7 * density).toInt(), (2 * density).toInt(), (7 * density).toInt(), (2 * density).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 6 * density
                    setColor(badgeBgColor)
                }
            }
            headerRow.addView(badgeView)

            val shortHeaderView = TextView(ctx).apply {
                text = item.headerText
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ctx.resources.getColor(R.color.app_text_color, null))
                setPadding((8 * density).toInt(), 0, 0, 0)
            }
            headerRow.addView(shortHeaderView)
            rowLayout.addView(headerRow)

            if (item.bodyText.isNotEmpty()) {
                val bodyView = TextView(ctx).apply {
                    text = item.bodyText
                    textSize = 13f
                    setTextColor(ctx.resources.getColor(R.color.now_playing_subtext, null))
                    setPadding(0, (4 * density).toInt(), 0, 0)
                }
                rowLayout.addView(bodyView)
            }

            val divider = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (1 * density).toInt()
                ).apply {
                    topMargin = (8 * density).toInt()
                }
                setBackgroundColor(Color.parseColor("#22888888"))
            }
            rowLayout.addView(divider)

            container.addView(rowLayout)
        }
    }

    private fun openNowPlayingApp() {
        val controller = currentController ?: return
        val sessionIntent = controller.sessionActivity
        if (sessionIntent != null) {
            try {
                sessionIntent.send()
                return
            } catch (e: Exception) {
                Log.e(TAG, "Error sending sessionActivity intent", e)
            }
        }

        try {
            val launchIntent = context?.packageManager?.getLaunchIntentForPackage(controller.packageName)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launchIntent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error launching app for package: ${controller.packageName}", e)
        }
    }

    override fun onResume() {
        super.onResume()
        checkPermissionAndSetupMedia()
        startCricketPolling()
    }

    override fun onPause() {
        super.onPause()
        tearDownMediaListeners()
        stopCricketPolling()
        progressHandler.removeCallbacks(progressUpdateRunnable)
    }

    private fun startCricketPolling() {
        isCricketPolling = true
        cricketPollHandler.removeCallbacks(cricketPollRunnable)
        cricketPollHandler.post(cricketPollRunnable)
    }

    private fun stopCricketPolling() {
        isCricketPolling = false
        cricketPollHandler.removeCallbacks(cricketPollRunnable)
    }

    private fun refreshCricketScoreAsync() {
        Thread {
            val match = CricketScoreFetcher.fetchIndiaLiveMatch()
            cricketPollHandler.post {
                val card = cricketScoreCard ?: return@post
                val titleView = cricketScoreTitle ?: return@post
                val subtitleView = cricketScoreSubtitle ?: return@post

                latestCricketMatch = match
                if (match != null && match.isLive) {
                    titleView.text = match.scoreLine
                    titleView.isSelected = true
                    subtitleView.text = match.statusLine
                    updateWidgetPlayersView(match)
                    context?.let { ctx ->
                        cricketWidgetBallsRow?.let { row ->
                            renderRecentBallsRow(ctx, row, match.recentBalls)
                        }
                    }
                    card.visibility = View.VISIBLE
                } else {
                    card.visibility = View.GONE
                }
            }
        }.start()
    }

    private fun checkPermissionAndSetupMedia() {
        val context = context ?: return
        val isGranted = isNotificationAccessGranted()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isDismissed = prefs.getBoolean(PREF_DISMISSED_PERMISSION, false)

        if (!isGranted) {
            tearDownMediaListeners()
            nowPlayingCard?.visibility = View.GONE
            permissionPromptCard?.visibility = if (isDismissed) View.GONE else View.VISIBLE
        } else {
            permissionPromptCard?.visibility = View.GONE
            setupMediaSessionListener()
        }
    }

    private fun isNotificationAccessGranted(): Boolean {
        val context = context ?: return false
        val enabledPackages = NotificationManagerCompat.getEnabledListenerPackages(context)
        if (enabledPackages.contains(context.packageName)) {
            return true
        }
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        return flat != null && flat.contains(context.packageName)
    }

    private fun setupMediaSessionListener() {
        val manager = mediaSessionManager ?: return
        val component = notificationListenerComponent ?: return

        if (!isSessionsListenerRegistered) {
            try {
                manager.addOnActiveSessionsChangedListener(
                    sessionsChangedListener,
                    component,
                    Handler(Looper.getMainLooper())
                )
                isSessionsListenerRegistered = true
            } catch (e: SecurityException) {
                Log.w(TAG, "Notification listener access not granted yet", e)
                return
            } catch (e: Exception) {
                Log.e(TAG, "Error adding sessions listener", e)
                return
            }
        }
        refreshActiveSessions()
    }

    private fun refreshActiveSessions() {
        val manager = mediaSessionManager ?: return
        val component = notificationListenerComponent ?: return
        if (!isNotificationAccessGranted()) return

        try {
            val controllers = manager.getActiveSessions(component)
            updateControllers(controllers)
        } catch (e: Exception) {
            Log.e(TAG, "Error refreshing active sessions", e)
        }
    }

    private fun updateControllers(controllers: List<MediaController>?) {
        val newController = controllers?.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: controllers?.firstOrNull()

        if (newController == null) {
            currentController?.unregisterCallback(mediaCallback)
            currentController = null
            progressHandler.removeCallbacks(progressUpdateRunnable)
            nowPlayingCard?.visibility = View.GONE
            return
        }

        if (currentController?.sessionToken != newController.sessionToken) {
            currentController?.unregisterCallback(mediaCallback)
            currentController = newController
            currentController?.registerCallback(mediaCallback, Handler(Looper.getMainLooper()))
        }

        updateMetadata(currentController?.metadata)
        updatePlaybackState(currentController?.playbackState)
    }

    private fun updateMetadata(metadata: MediaMetadata?) {
        val titleView = nowPlayingTitle ?: return
        val artistView = nowPlayingArtist ?: return
        val artView = nowPlayingArt ?: return

        currentTrackDurationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

        val description = metadata?.description
        val title = description?.title?.toString()
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: currentController?.packageName?.let { getAppLabel(it) }
            ?: getString(R.string.app_name)

        val artist = description?.subtitle?.toString()
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""

        titleView.text = title
        titleView.isSelected = true

        if (artist.isNotEmpty()) {
            artistView.text = artist
            artistView.visibility = View.VISIBLE
        } else {
            artistView.visibility = View.GONE
        }

        val bitmap = description?.iconBitmap
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)

        if (bitmap != null) {
            artView.setImageBitmap(bitmap)
        } else {
            val uri = description?.iconUri
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)?.let { Uri.parse(it) }
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ART_URI)?.let { Uri.parse(it) }

            if (uri != null) {
                loadArtUri(uri, artView)
            } else {
                artView.setImageResource(R.drawable.ic_music_note)
            }
        }

        updateProgressBar()
    }

    private fun loadArtUri(uri: Uri, imageView: ImageView) {
        val resolver = context?.contentResolver ?: return
        Thread {
            try {
                val bitmap = resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
                if (bitmap != null) {
                    imageView.post { imageView.setImageBitmap(bitmap) }
                } else {
                    imageView.post { imageView.setImageResource(R.drawable.ic_music_note) }
                }
            } catch (e: Exception) {
                imageView.post { imageView.setImageResource(R.drawable.ic_music_note) }
            }
        }.start()
    }

    private fun updatePlaybackState(state: PlaybackState?) {
        val card = nowPlayingCard ?: return
        val playPauseBtn = btnNowPlayingPlayPause ?: return

        if (state == null || state.state == PlaybackState.STATE_NONE || state.state == PlaybackState.STATE_STOPPED) {
            progressHandler.removeCallbacks(progressUpdateRunnable)
            card.visibility = View.GONE
            return
        }

        card.visibility = View.VISIBLE
        val isPlaying = state.state == PlaybackState.STATE_PLAYING
        playPauseBtn.setImageResource(
            if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow
        )

        progressHandler.removeCallbacks(progressUpdateRunnable)
        updateProgressBar()
        if (isPlaying) {
            progressHandler.postDelayed(progressUpdateRunnable, 1000L)
        }
    }

    private fun tearDownMediaListeners() {
        if (isSessionsListenerRegistered) {
            try {
                mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
            } catch (e: Exception) {
                Log.e(TAG, "Error removing sessions listener", e)
            }
            isSessionsListenerRegistered = false
        }
        currentController?.unregisterCallback(mediaCallback)
        currentController = null
    }

    private fun getAppLabel(packageName: String): String? {
        return try {
            val pm = context?.packageManager ?: return null
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString()
        } catch (e: Exception) {
            null
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        tearDownMediaListeners()
        progressHandler.removeCallbacks(progressUpdateRunnable)
        recyclerView = null
        adapter = null
        layoutManager = null
        nowPlayingCard = null
        nowPlayingContent = null
        nowPlayingArt = null
        nowPlayingTitle = null
        nowPlayingArtist = null
        btnNowPlayingPrev = null
        btnNowPlayingRewind = null
        btnNowPlayingPlayPause = null
        btnNowPlayingFastForward = null
        btnNowPlayingNext = null
        nowPlayingProgressContainer = null
        nowPlayingSeekBar = null
        nowPlayingElapsed = null
        nowPlayingDuration = null
        permissionPromptCard = null
        btnDismissPermission = null
        cricketScoreCard = null
        cricketScoreTitle = null
        cricketScoreSubtitle = null
        cricketWidgetPlayersRow = null
        cricketWidgetBatters = null
        cricketWidgetBowler = null
        cricketWidgetBallsRow = null
    }
}
