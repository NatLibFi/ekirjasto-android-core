package org.librarysimplified.viewer.audiobook

import android.os.Bundle
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.View.GONE
import android.view.View.INVISIBLE
import android.view.View.VISIBLE
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.core.view.MenuItemCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import com.google.android.material.bottomnavigation.BottomNavigationView
import io.reactivex.disposables.CompositeDisposable
import org.librarysimplified.audiobook.api.PlayerEvent
import org.librarysimplified.audiobook.api.PlayerEvent.PlayerEventError
import org.librarysimplified.audiobook.api.PlayerEvent.PlayerEventWithPosition.PlayerEventChapterWaiting
import org.librarysimplified.audiobook.api.PlayerEvent.PlayerEventWithPosition.PlayerEventPlaybackBuffering
import org.librarysimplified.audiobook.api.PlayerEvent.PlayerEventWithPosition.PlayerEventPlaybackPaused
import org.librarysimplified.audiobook.api.PlayerEvent.PlayerEventWithPosition.PlayerEventPlaybackPreparing
import org.librarysimplified.audiobook.api.PlayerEvent.PlayerEventWithPosition.PlayerEventPlaybackProgressUpdate
import org.librarysimplified.audiobook.api.PlayerEvent.PlayerEventWithPosition.PlayerEventPlaybackStarted
import org.librarysimplified.audiobook.api.PlayerEvent.PlayerEventWithPosition.PlayerEventPlaybackStopped
import org.librarysimplified.audiobook.api.PlayerEvent.PlayerEventWithPosition.PlayerEventPlaybackWaitingForAction
import org.librarysimplified.audiobook.api.PlayerEvent.PlayerEventWithPosition.PlayerWaitReason.NETWORK_SETTINGS_DO_NOT_PERMIT_DOWNLOADS_OR_STREAMING
import org.librarysimplified.audiobook.api.PlayerEvent.PlayerEventWithPosition.PlayerWaitReason.NETWORK_UNAVAILABLE
import org.librarysimplified.audiobook.api.PlayerPauseReason
import org.librarysimplified.audiobook.api.PlayerSleepTimer
import org.librarysimplified.audiobook.api.PlayerSleepTimerConfiguration
import org.librarysimplified.audiobook.api.PlayerSleepTimerEvent
import org.librarysimplified.audiobook.api.PlayerSleepTimerEvent.PlayerSleepTimerFinished
import org.librarysimplified.audiobook.api.PlayerSleepTimerEvent.PlayerSleepTimerStatusChanged
import org.librarysimplified.audiobook.manifest.api.PlayerManifestPositionMetadata
import org.librarysimplified.audiobook.manifest.api.PlayerMillisecondsAbsolute
import org.librarysimplified.audiobook.views.PlayerModel
import org.librarysimplified.audiobook.views.PlayerTimeStrings
import org.librarysimplified.audiobook.views.PlayerViewCommand
import org.librarysimplified.services.api.Services
import org.nypl.simplified.books.covers.BookCoverProviderType
import org.nypl.simplified.feeds.api.FeedEntry
import org.nypl.simplified.profiles.controller.api.ProfilesControllerType
import org.slf4j.LoggerFactory
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * The e-kirjasto audiobook player screen.
 *
 * This is a re-skin of the audiobook 24.0.0 stock `PlayerFragment`: it drives the same global
 * [PlayerModel] but inflates e-kirjasto's custom layout (top + bottom toolbars, back button) and
 * uses e-kirjasto's view ids. Unlike the old (audiobook 12.x) fragment, it does NOT do its own
 * seekbar/playback-speed bookkeeping, audio focus, or media-session handling — the 24.x player
 * reports accurate positions via [PlayerManifestPositionMetadata] and the library's
 * focus/bluetooth/media-control watchers handle the rest.
 */

class EkirjaPlayerFragment : Fragment(R.layout.ekirjasto_audio_player_view) {

  private val logger =
    LoggerFactory.getLogger(EkirjaPlayerFragment::class.java)

  private lateinit var toolbar: Toolbar
  private lateinit var bottomToolbar: BottomNavigationView
  private lateinit var backButton: LinearLayout
  private lateinit var coverView: ImageView
  private lateinit var titleView: TextView
  private lateinit var authorView: TextView
  private lateinit var chapterView: TextView
  private lateinit var remainingBookTimeView: TextView
  private lateinit var playPauseButton: ImageView
  private lateinit var skipForwardButton: ImageView
  private lateinit var skipBackwardButton: ImageView
  private lateinit var skipForwardText: TextView
  private lateinit var skipBackwardText: TextView
  private lateinit var sleepTimerStatusText: TextView
  private lateinit var seekBar: SeekBar
  private lateinit var timeCurrentView: TextView
  private lateinit var timeRemainingView: TextView
  private lateinit var commandsView: View
  private lateinit var downloadingView: ProgressBar
  private lateinit var waitingView: TextView

  private lateinit var menuPlaybackRate: MenuItem
  private lateinit var menuSleep: MenuItem
  private lateinit var menuTOC: MenuItem
  private lateinit var menuAddBookmark: MenuItem

  private var subscriptions = CompositeDisposable()
  private var seekDragging = false

  /*
   * The minimum (lower bound) of the current reading-order item on the absolute timeline. The
   * seek bar works in offsets relative to this. Updated on every position event.
   */

  @Volatile
  private var positionMin: PlayerMillisecondsAbsolute = PlayerMillisecondsAbsolute(0)

  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)

    this.toolbar = view.findViewById(R.id.audioBookToolbar)
    this.bottomToolbar = view.findViewById(R.id.audioBookBottomToolbar)
    this.backButton = view.findViewById(R.id.backButton)
    this.coverView = view.findViewById(R.id.player_cover)
    this.titleView = view.findViewById(R.id.player_title)
    this.authorView = view.findViewById(R.id.player_author)
    this.chapterView = view.findViewById(R.id.player_spine_element)
    this.remainingBookTimeView = view.findViewById(R.id.player_remaining_book_time)
    this.playPauseButton = view.findViewById(R.id.player_play_button)
    this.skipForwardButton = view.findViewById(R.id.player_jump_forwards)
    this.skipBackwardButton = view.findViewById(R.id.player_jump_backwards)
    this.skipForwardText = view.findViewById(R.id.player_jump_forwards_text)
    this.skipBackwardText = view.findViewById(R.id.player_jump_backwards_text)
    this.sleepTimerStatusText = view.findViewById(R.id.player_sleep_timer_status)
    this.seekBar = view.findViewById(R.id.player_progress)
    this.timeCurrentView = view.findViewById(R.id.player_time)
    this.timeRemainingView = view.findViewById(R.id.player_time_maximum)
    this.commandsView = view.findViewById(R.id.player_commands)
    this.downloadingView = view.findViewById(R.id.player_downloading_chapter)
    this.waitingView = view.findViewById(R.id.player_waiting_buffering)

    /*
     * Apply window insets so the player doesn't overlap the system bars.
     */

    ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
      val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
      v.updateLayoutParams<android.view.ViewGroup.MarginLayoutParams> {
        topMargin = bars.top
        leftMargin = bars.left
        rightMargin = bars.right
        bottomMargin = bars.bottom
      }
      WindowInsetsCompat.CONSUMED
    }

    this.waitingView.text = ""
    this.seekBar.isEnabled = false

    this.backButton.findViewById<TextView>(R.id.backText).text = this.resources.getString(R.string.audiobook_accessibility_navigation_back)
    this.backButton.setOnClickListener {
      PlayerModel.submitViewCommand(PlayerViewCommand.PlayerViewNavigationCloseAll)
    }
    this.playPauseButton.setOnClickListener {
      PlayerModel.playOrPauseAsAppropriate(PlayerPauseReason.PAUSE_REASON_USER_EXPLICITLY_PAUSED)
    }
    this.skipForwardButton.setOnClickListener { PlayerModel.skipForward() }
    this.skipBackwardButton.setOnClickListener { PlayerModel.skipBack() }
    this.configureSkipControls()
    this.seekBar.setOnTouchListener { _, event -> this.handleTouchOnSeekbar(event) }

    this.toolbar.setNavigationOnClickListener {
      PlayerModel.submitViewCommand(PlayerViewCommand.PlayerViewNavigationCloseAll)
    }

    this.configureToolbarMenus()
    this.updatePlaybackRateMenu(this.initialPlaybackRate())
    this.updateSleepTimerStatus(PlayerSleepTimer.status.configuration)

    this.titleView.text = PlayerModel.bookTitle
    this.authorView.text = PlayerModel.bookAuthor
    this.loadCoverImage()
  }

  private fun configureSkipControls() {
    val profile = Services.serviceDirectory()
      .requireService(ProfilesControllerType::class.java)
      .profileCurrent()
    val preferences = profile.preferences()
    val backwardSeconds = TimeUnit.SECONDS.convert(
      preferences.audioBookPlaybackSkipIntervalBackwardMs,
      TimeUnit.MILLISECONDS
    )
    val forwardSeconds = TimeUnit.SECONDS.convert(
      preferences.audioBookPlaybackSkipIntervalForwardMs,
      TimeUnit.MILLISECONDS
    )

    this.skipBackwardButton.contentDescription = this.getString(
      R.string.audio_book_accessibility_backward_seconds,
      backwardSeconds
    )
    this.skipForwardButton.contentDescription = this.getString(
      R.string.audio_book_accessibility_forward_seconds,
      forwardSeconds
    )
    this.skipBackwardText.text = this.getString(
      R.string.audio_book_skip_seconds,
      backwardSeconds
    )
    this.skipForwardText.text = this.getString(
      R.string.audio_book_skip_seconds,
      forwardSeconds
    )
  }

  /**
   * Load the book cover directly into the cover view. This uses the cover provider's own async
   * loader (with placeholder handling), which is reliable on first open — unlike reading the
   * (possibly not-yet-set) PlayerModel.coverImage bitmap. The activity separately sets
   * PlayerModel.coverImage for the media notification.
   */

  private fun loadCoverImage() {
    val parameters = AudioBookViewerModel.parameters ?: return
    try {
      val covers =
        Services.serviceDirectory().requireService(BookCoverProviderType::class.java)
      covers.loadCoverInto(
        entry = FeedEntry.FeedEntryOPDS(parameters.accountID, parameters.opdsEntry),
        hasBadge = false,
        imageView = this.coverView,
        width = 0,
        height = 0
      )
    } catch (e: Exception) {
      this.logger.error("could not load cover image: ", e)
    }
  }

  override fun onStart() {
    super.onStart()

    this.subscriptions = CompositeDisposable()
    this.subscriptions.add(PlayerModel.playerEvents.subscribe(this::onPlayerEvent))
    this.subscriptions.add(PlayerSleepTimer.events.subscribe(this::onSleepTimerEvent))
    this.setPlayPauseButtonAppropriately()
  }

  override fun onStop() {
    super.onStop()
    this.subscriptions.dispose()
  }

  private fun initialPlaybackRate(): Double {
    val preferences = Services.serviceDirectory()
      .requireService(ProfilesControllerType::class.java)
      .profileCurrent()
      .preferences()
    val bookID = AudioBookViewerModel.parameters?.bookID?.value()

    return bookID?.let(preferences.playbackRates::get)?.speed
      ?: preferences.audioBookPlaybackDefaultRate.speed
  }

  private fun updatePlaybackRateMenu(rate: Double) {
    val formattedRate = String.format(Locale.ROOT, "%.2f", rate).removeSuffix("0")
    this.menuPlaybackRate.title = this.getString(
      R.string.audiobook_player_menu_playback_rate_value,
      formattedRate
    )
    MenuItemCompat.setContentDescription(
      this.menuPlaybackRate,
      this.getString(
        R.string.audiobook_player_menu_playback_rate_accessibility,
        formattedRate
      )
    )
  }

  private fun configureToolbarMenus() {
    this.toolbar.inflateMenu(R.menu.top_toolbar_menu)
    this.bottomToolbar.inflateMenu(R.menu.bottom_toolbar_menu)

    this.menuTOC = this.toolbar.menu.findItem(R.id.player_menu_toc)
    this.menuTOC.setOnMenuItemClickListener {
      PlayerModel.submitViewCommand(PlayerViewCommand.PlayerViewNavigationTOCOpen)
      true
    }

    this.menuPlaybackRate = this.bottomToolbar.menu.findItem(R.id.player_menu_playback_rate)
    this.menuPlaybackRate.title = this.resources.getString(R.string.audiobook_player_menu_playback_rate_title)
    this.menuPlaybackRate.setOnMenuItemClickListener {
      PlayerModel.submitViewCommand(PlayerViewCommand.PlayerViewNavigationPlaybackRateMenuOpen)
      true
    }

    this.menuSleep = this.bottomToolbar.menu.findItem(R.id.player_menu_sleep)
    this.menuSleep.title = this.resources.getString(R.string.audiobook_player_menu_sleep_title)
    this.menuSleep.setOnMenuItemClickListener {
      PlayerModel.submitViewCommand(PlayerViewCommand.PlayerViewNavigationSleepMenuOpen)
      true
    }

    this.menuAddBookmark = this.bottomToolbar.menu.findItem(R.id.player_menu_add_bookmark)
    this.menuAddBookmark.title= this.resources.getString(R.string.audiobook_player_menu_add_bookmark_title)
    this.menuAddBookmark.setOnMenuItemClickListener {
      PlayerModel.bookmarkCreate()
      true
    }
  }

  private fun setPlayPauseButtonAppropriately() {
    if (PlayerModel.isPlaying) {
      this.setButtonToShowPause()
    } else {
      this.setButtonToShowPlay()
    }
  }

  private fun setButtonToShowPause() {
    this.playPauseButton.setImageResource(R.drawable.elibrary_pause_round_icon)
    this.playPauseButton.contentDescription = this.getString(R.string.audiobook_accessibility_pause)
    this.playPauseButton.setOnClickListener {
      PlayerModel.pause(PlayerPauseReason.PAUSE_REASON_USER_EXPLICITLY_PAUSED)
    }
  }

  private fun setButtonToShowPlay() {
    this.playPauseButton.setImageResource(R.drawable.elibrary_play_icon)
    this.playPauseButton.contentDescription = this.getString(R.string.audiobook_accessibility_play)
    this.playPauseButton.setOnClickListener {
      PlayerModel.play()
    }
  }

  private fun onPlayerEvent(event: PlayerEvent) {
    when (event) {
      is PlayerEventPlaybackStarted -> {
        this.showCommands()
        this.setButtonToShowPause()
        this.seekBar.isEnabled = true
        this.onEventUpdateTimeRelatedUI(event.positionMetadata)
      }
      is PlayerEventPlaybackProgressUpdate -> {
        this.showCommands()
        this.onEventUpdateTimeRelatedUI(event.positionMetadata)
      }
      is PlayerEventPlaybackPaused -> {
        this.showCommands()
        this.setButtonToShowPlay()
        this.onEventUpdateTimeRelatedUI(event.positionMetadata)
      }
      is PlayerEventPlaybackStopped -> {
        this.showCommands()
        this.setButtonToShowPlay()
        this.onEventUpdateTimeRelatedUI(event.positionMetadata)
      }
      is PlayerEventPlaybackBuffering -> {
        if (event.isStreaming) {
          this.showWaiting(this.getString(R.string.audio_book_player_buffering))
        } else {
          this.showCommands()
        }
        this.onEventUpdateTimeRelatedUI(event.positionMetadata)
      }
      is PlayerEventPlaybackPreparing -> {
        if (event.isStreaming) {
          this.showWaiting(this.getString(R.string.audio_book_player_preparing))
        } else {
          this.showCommands()
        }
        this.onEventUpdateTimeRelatedUI(event.positionMetadata)
      }
      is PlayerEventChapterWaiting -> {
        val message = when (event.reason) {
          NETWORK_SETTINGS_DO_NOT_PERMIT_DOWNLOADS_OR_STREAMING ->
            this.getString(R.string.audio_book_player_waiting_network_settings)
          NETWORK_UNAVAILABLE ->
            this.getString(R.string.audio_book_player_waiting_network_unavailable)
        }
        this.showWaiting(message)
        this.onEventUpdateTimeRelatedUI(event.positionMetadata)
      }
      is PlayerEventPlaybackWaitingForAction -> {
        this.showCommands()
        this.setButtonToShowPlay()
        this.onEventUpdateTimeRelatedUI(event.positionMetadata)
      }
      is PlayerEventError -> {
        this.showError(
          this.getString(R.string.audio_book_player_error, event.errorCode)
        )
      }
      is PlayerEvent.PlayerEventPlaybackRateChanged -> {
        this.updatePlaybackRateMenu(event.rate.speed)
      }
      is PlayerEvent.PlayerEventWithPosition.PlayerEventChapterCompleted,
      is PlayerEvent.PlayerEventWithPosition.PlayerEventCreateBookmark,
      is PlayerEvent.PlayerEventDeleteBookmark,
      is PlayerEvent.PlayerEventManifestUpdated,
      is PlayerEvent.PlayerAccessibilityEvent -> {
        // Nothing to do
      }
    }
  }

  private fun showCommands() {
    this.downloadingView.visibility = GONE
    this.commandsView.visibility = VISIBLE
    this.waitingView.text = ""
  }

  private fun showWaiting(message: String) {
    this.downloadingView.visibility = VISIBLE
    this.commandsView.visibility = INVISIBLE
    this.waitingView.text = message
  }

  private fun showError(message: String) {
    this.downloadingView.visibility = GONE
    this.commandsView.visibility = INVISIBLE
    this.waitingView.text = message
  }

  private fun handleTouchOnSeekbar(event: MotionEvent?): Boolean {
    return when (event?.action) {
      MotionEvent.ACTION_DOWN -> {
        this.seekDragging = true
        this.seekBar.onTouchEvent(event)
      }
      MotionEvent.ACTION_UP -> {
        if (this.seekDragging) {
          this.seekDragging = false
          this.seekBar.progress = this.seekProgressAt(event.x)
          val newOffset =
            PlayerMillisecondsAbsolute(this.positionMin.value + this.seekBar.progress.toLong())
          PlayerModel.movePlayheadToAbsoluteTime(newOffset)
        }
        this.seekBar.onTouchEvent(event)
        this.seekBar.performClick()
      }
      MotionEvent.ACTION_CANCEL -> {
        this.seekDragging = false
        this.seekBar.onTouchEvent(event)
      }
      else ->
        this.seekBar.onTouchEvent(event)
    }
  }

  private fun onEventUpdateTimeRelatedUI(positionMetadata: PlayerManifestPositionMetadata) {
    val lower = positionMetadata.tocItem.intervalAbsoluteMilliseconds.lower()
    val upperRelative = positionMetadata.tocItem.intervalAbsoluteMilliseconds.size().value.toInt()
    val progress = positionMetadata.tocItemPosition.millis.toInt()

    this.positionMin = lower
    this.seekBar.max = upperRelative
    this.seekBar.isEnabled = true
    if (!this.seekDragging) {
      this.seekBar.progress = progress
    }

    this.chapterView.text = positionMetadata.tocItem.title
    this.titleView.text = PlayerModel.bookTitle
    this.authorView.text = PlayerModel.bookAuthor

    this.remainingBookTimeView.text =
      PlayerTimeStrings.remainingBookTime(this.requireContext(), positionMetadata.totalRemainingBookTime)
    this.timeRemainingView.text =
      PlayerTimeStrings.remainingTOCItemTime(positionMetadata.tocItemRemaining)
    this.timeCurrentView.text =
      PlayerTimeStrings.elapsedTOCItemTime(positionMetadata.tocItemPosition)
  }

  private fun onSleepTimerEvent(event: PlayerSleepTimerEvent) {
    when (event) {
      PlayerSleepTimerFinished -> {
        this.updateSleepTimerStatus(PlayerSleepTimerConfiguration.Off)
      }
      is PlayerSleepTimerStatusChanged -> {
        this.updateSleepTimerStatus(event.newStatus.configuration)
      }
    }
  }

  private fun updateSleepTimerStatus(configuration: PlayerSleepTimerConfiguration) {
    val status = when (configuration) {
      is PlayerSleepTimerConfiguration.WithDuration ->
        this.getString(
          R.string.audio_book_sleep_timer_remaining_minutes,
          configuration.duration.standardMinutes
        )
      PlayerSleepTimerConfiguration.EndOfChapter ->
        this.getString(R.string.audio_book_sleep_timer_end_of_chapter)
      PlayerSleepTimerConfiguration.Off ->
        this.getString(R.string.audio_book_sleep_timer_off)
    }

    this.menuSleep.setIcon(
      if (configuration == PlayerSleepTimerConfiguration.Off) {
        R.drawable.baseline_work_24
      } else {
        R.drawable.baseline_work_filled_24
      }
    )

    this.sleepTimerStatusText.text = status
    this.sleepTimerStatusText.visibility = if (configuration == PlayerSleepTimerConfiguration.Off) {
      INVISIBLE
    } else {
      VISIBLE
    }
  }

  /**
   * Convert a touch position into a seek-bar progress value. This is needed for taps because the
   * platform SeekBar does not always update its progress from a tap before the custom listener
   * handles ACTION_UP.
   */

  private fun seekProgressAt(x: Float): Int {
    val usableWidth = this.seekBar.width - this.seekBar.paddingLeft - this.seekBar.paddingRight
    if (usableWidth <= 0 || this.seekBar.max <= 0) {
      return this.seekBar.progress
    }

    val position = (x - this.seekBar.paddingLeft)
      .coerceIn(0.0f, usableWidth.toFloat())
    return (position / usableWidth * this.seekBar.max).roundToInt()
  }
}
