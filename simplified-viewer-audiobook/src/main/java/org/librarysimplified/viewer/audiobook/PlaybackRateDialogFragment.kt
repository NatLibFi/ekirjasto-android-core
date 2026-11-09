package org.librarysimplified.viewer.audiobook

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import com.google.android.material.slider.Slider
import org.librarysimplified.audiobook.api.PlayerPlaybackRate
import org.librarysimplified.audiobook.views.PlayerModel
import java.util.Locale

class PlaybackRateDialogFragment : DialogFragment(R.layout.dialog_playback_rate) {

  private val rates = doubleArrayOf(0.75, 1.0, 1.25, 1.5, 2.0, 3.0)

  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    super.onViewCreated(view, savedInstanceState)

    val value = view.findViewById<TextView>(R.id.playback_rate_value)
    val slider = view.findViewById<Slider>(R.id.playback_rate_slider)
    val initialRate = requireArguments().getDouble(ARGUMENT_RATE).toFloat()

    slider.valueFrom = 0.5f
    slider.valueTo = 3.0f
    slider.stepSize = 0.05f
    slider.value = initialRate.coerceIn(slider.valueFrom, slider.valueTo)

    fun updateValue(rate: Float) {
      value.text = String.format(Locale.ROOT, "%.2f×", rate)
    }

    updateValue(slider.value)
    slider.addOnChangeListener { _, rate, _ -> updateValue(rate) }

    rates.forEachIndexed { index, rate ->
      val button = view.findViewById<View>(PRESET_IDS[index])
      button.setOnClickListener { slider.value = rate.toFloat() }
    }

    view.findViewById<View>(R.id.playback_rate_cancel).setOnClickListener {
      dismiss()
    }
    view.findViewById<View>(R.id.playback_rate_apply).setOnClickListener {
      PlayerModel.setPlaybackRate(PlayerPlaybackRate(slider.value.toDouble()))
      dismiss()
    }
  }

  override fun onStart() {
    super.onStart()
    dialog?.window?.setLayout(
      (resources.displayMetrics.widthPixels * 0.92f).toInt(),
      android.view.WindowManager.LayoutParams.WRAP_CONTENT
    )
  }

  companion object {
    private const val ARGUMENT_RATE = "playbackRate"
    private val PRESET_IDS = intArrayOf(
      R.id.playback_rate_075,
      R.id.playback_rate_100,
      R.id.playback_rate_125,
      R.id.playback_rate_150,
      R.id.playback_rate_200,
      R.id.playback_rate_300
    )

    fun create(rate: Double): PlaybackRateDialogFragment {
      return PlaybackRateDialogFragment().apply {
        arguments = Bundle().apply { putDouble(ARGUMENT_RATE, rate) }
      }
    }
  }
}
