package com.ooustream.iptv.multiview

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.util.AttributeSet
import android.view.Gravity
import android.graphics.PixelFormat
import android.view.SurfaceView
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.ui.PlayerView
import coil.load
import coil.transform.CircleCropTransformation
import com.ooustream.iptv.R
import com.ooustream.iptv.data.model.LiveStream

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MultiViewSlotView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : FrameLayout(context, attrs, defStyle) {

    var slotIndex: Int = 0
        set(value) {
            field = value
            updateSlotNumber()
        }

    private val playerView: PlayerView
    private val channelBadge: LinearLayout
    private val channelNameText: TextView
    private val liveDot: View
    private val liveText: TextView
    private val audioIndicator: LinearLayout
    private val slotNumberBadge: TextView
    private val emptyIcon: ImageView
    private val emptyText: TextView
    private val signalLostOverlay: LinearLayout
    private val signalLostText: TextView
    private val retryingText: TextView
    private var signalLost = false
    /** Title + detail shown instead of "Signal Lost" (a tile held for want of a connection). */
    private var notice: Pair<String, String>? = null
    private val emptyCover: View
    /** A channel is in this tile. Health dot and overlays are for tiles that have one. */
    private var hasChannel = false
    private val healthDot: View
    private val recoveryFadeMask: View
    private val recoverySpinner: ProgressBar

    // Channel logo shown while waiting for first frame on a new channel (Fix 6)
    private val channelLogoImage: ImageView

    // Border-flash animator for audio switch feedback (Fix 7)
    private var audioFlashAnimator: ValueAnimator? = null

    // Pulsing animation for LIVE dot
    private var livePulseAnimator: ObjectAnimator? = null

    init {
        // This view is a rendering container only — focus lives on the parent FrameLayout
        isFocusable = false
        isFocusableInTouchMode = false

        setBackgroundResource(R.drawable.bg_multiview_slot)
        // No clipToOutline — SurfaceView ignores view clipping and background
        // resource swaps on focus would trigger outline recomputation + glitches

        // Video surface
        playerView = PlayerView(context).apply {
            useController = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            (videoSurfaceView as? SurfaceView)?.let { sv ->
                sv.setZOrderMediaOverlay(false)
                // OPAQUE format prevents transparent bleed-through when no video content
                // is rendering — surface shows black instead of punching through to window
                sv.holder.setFormat(PixelFormat.OPAQUE)
            }
        }
        addView(playerView)

        // Covers the video surface while the tile has no channel. A SurfaceView keeps showing
        // its last frame after the player is released (it must not be hidden: MultiView rule,
        // SurfaceView never GONE), so a removed channel's picture stayed in the tile (owner,
        // .107, 2026-12-08). An opaque view over it is what the recovery mask already does.
        emptyCover = View(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).also {
                val inset = dp(2) // keep the slot background's border visible
                it.setMargins(inset, inset, inset, inset)
            }
            setBackgroundColor(0xFF0D0D12.toInt())
        }
        addView(emptyCover)

        // NO gradient over the picture. Until 2026-12-08 every tile had a bottom-up dark gradient
        // (95% black at the bottom edge) whose height was 30% of the SCREEN, not of the tile: on a
        // 1+3 side tile (a third of the screen tall) it covered about 90% of the picture. Nothing
        // is drawn under it that needs it: the badges carry their own backgrounds. Owner,
        // 2026-12-08: "remove the black film over the channels", "see all channels clearly".

        // Channel badge (top-left)
        channelBadge = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xB3000000.toInt())
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).also {
                it.gravity = Gravity.TOP or Gravity.START
                it.setMargins(dp(6), dp(6), 0, 0)
            }
            visibility = GONE
        }

        channelNameText = TextView(context).apply {
            textSize = 11f  // bumped from 9f for 10-foot legibility
            setTextColor(Color.WHITE)
            maxLines = 1
        }
        channelBadge.addView(channelNameText)

        // LIVE dot
        liveDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(5), dp(5)).also {
                it.setMargins(dp(6), 0, dp(3), 0)
            }
            setBackgroundResource(R.drawable.bg_live_dot)
        }
        channelBadge.addView(liveDot)

        liveText = TextView(context).apply {
            text = "LIVE"
            textSize = 11f  // bumped from 8f for 10-foot legibility
            setTextColor(Color.WHITE)
            letterSpacing = 0.06f
        }
        channelBadge.addView(liveText)
        addView(channelBadge)

        // Audio indicator (top-right)
        audioIndicator = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0x26FFD700.toInt())
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).also {
                it.gravity = Gravity.TOP or Gravity.END
                it.setMargins(0, dp(6), dp(6), 0)
            }
            visibility = GONE
        }

        val audioText = TextView(context).apply {
            text = "AUDIO"
            textSize = 11f  // bumped from 9f for 10-foot legibility
            setTextColor(0xFFFFD700.toInt())
            letterSpacing = 0.03f
        }
        audioIndicator.addView(audioText)
        addView(audioIndicator)

        // Slot number badge (bottom-right, always visible)
        slotNumberBadge = TextView(context).apply {
            textSize = 12f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_slot_number_badge)
            layoutParams = LayoutParams(dp(28), dp(28)).also {
                it.gravity = Gravity.BOTTOM or Gravity.END
                it.setMargins(0, 0, dp(8), dp(8))
            }
        }
        addView(slotNumberBadge)

        // Empty state icon
        emptyIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_slot_empty)
            layoutParams = LayoutParams(dp(48), dp(48)).also {
                it.gravity = Gravity.CENTER
            }
            alpha = 0.15f
        }
        addView(emptyIcon)

        // Empty state text
        emptyText = TextView(context).apply {
            text = "Select Channel"
            textSize = 12f
            setTextColor(0x33FFFFFF)
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).also {
                it.gravity = Gravity.CENTER
                it.topMargin = dp(32)
            }
        }
        addView(emptyText)

        // Signal Lost overlay (centered, shown when stream fails all retries)
        signalLostOverlay = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xCC0A0A0A.toInt())
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            visibility = GONE
        }
        val signalLostIcon = TextView(context).apply {
            text = "\u26A0"
            textSize = 24f
            gravity = Gravity.CENTER
        }
        signalLostOverlay.addView(signalLostIcon)
        signalLostText = TextView(context).apply {
            text = "Signal Lost"
            textSize = 12f
            setTextColor(0xCCFF5252.toInt())
            gravity = Gravity.CENTER
        }
        signalLostOverlay.addView(signalLostText)
        retryingText = TextView(context).apply {
            text = "Retrying..."
            textSize = 9f
            setTextColor(0x66FFFFFF)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).also {
                it.topMargin = dp(8)
                it.marginStart = dp(16)
                it.marginEnd = dp(16)
            }
        }
        signalLostOverlay.addView(retryingText)
        addView(signalLostOverlay)

        // Health indicator dot (bottom-left, color-coded)
        healthDot = View(context).apply {
            layoutParams = LayoutParams(dp(6), dp(6)).also {
                it.gravity = Gravity.BOTTOM or Gravity.START
                it.setMargins(dp(10), 0, 0, dp(10))
            }
            setBackgroundColor(0xFF4CAF50.toInt()) // Green default
            visibility = GONE
        }
        addView(healthDot)

        // Recovery fade mask — dark overlay shown during hard/nuclear reset to hide visual glitches
        recoveryFadeMask = View(context).apply {
            setBackgroundColor(0xFF0A0A0A.toInt())
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            alpha = 0f
            visibility = GONE
        }
        addView(recoveryFadeMask)

        // Recovery spinner — shown during nuclear reset (gold tint, centered)
        recoverySpinner = ProgressBar(context).apply {
            isIndeterminate = true
            layoutParams = LayoutParams(dp(32), dp(32)).also {
                it.gravity = Gravity.CENTER
            }
            indeterminateTintList = android.content.res.ColorStateList.valueOf(0xFFFFD700.toInt())
            visibility = GONE
        }
        addView(recoverySpinner)

        // Channel logo — centered ~48dp ImageView shown while waiting for first video frame after
        // a channel is assigned. Same recovery-mask z-order: sits above the mask so it's visible
        // during the load gap. Dismissed by hideChannelLogo(), called from hideRecoveryMask()
        // so both share the same onRenderedFirstFrame signal. (Fix 6)
        channelLogoImage = ImageView(context).apply {
            layoutParams = LayoutParams(dp(48), dp(48)).also {
                it.gravity = Gravity.CENTER
            }
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            alpha = 0f
            visibility = GONE
        }
        addView(channelLogoImage)

        updateSlotNumber()
    }

    fun getPlayerView(): PlayerView = playerView

    fun setChannel(channel: LiveStream) {
        channelNameText.text = channel.name
        channelBadge.visibility = VISIBLE
        hasChannel = true
        emptyCover.visibility = GONE
        notice = null
        renderSignalOverlay()
        emptyIcon.visibility = GONE
        emptyText.visibility = GONE

        // Show channel logo + spinner while waiting for first frame on this channel. (Fix 6)
        // hideRecoveryMask() (called on onRenderedFirstFrame) will dismiss both.
        showRecoveryMask(withSpinner = true)
        showChannelLogo(channel.streamIcon)

        // Start LIVE dot pulsing
        startLivePulse()
    }

    /**
     * Loads the channel logo into the centered ImageView shown during initial buffering.
     * Falls back to showing only the spinner on load failure.
     */
    private fun showChannelLogo(iconUrl: String?) {
        if (iconUrl.isNullOrBlank()) {
            // No logo URL — spinner alone is sufficient
            channelLogoImage.visibility = GONE
            return
        }
        channelLogoImage.visibility = VISIBLE
        channelLogoImage.alpha = 0f
        channelLogoImage.load(iconUrl) {
            transformations(CircleCropTransformation())
            crossfade(true)
            listener(
                onSuccess = { _, _ ->
                    channelLogoImage.animate().alpha(1f).setDuration(200).start()
                },
                onError = { _, _ ->
                    channelLogoImage.visibility = GONE
                }
            )
        }
    }

    private fun hideChannelLogo() {
        channelLogoImage.animate()
            .alpha(0f)
            .setDuration(150)
            .withEndAction { channelLogoImage.visibility = GONE }
            .start()
    }

    fun clearChannel() {
        channelBadge.visibility = GONE
        hasChannel = false
        emptyCover.visibility = VISIBLE
        healthDot.visibility = GONE
        signalLost = false
        notice = null
        renderSignalOverlay()
        emptyIcon.visibility = VISIBLE
        emptyText.visibility = VISIBLE
        stopLivePulse()
        // An empty slot has nothing loading, and a radio slot's logo stays up until now.
        hideRecoveryMask(0)
    }

    fun setAudioActive(active: Boolean) {
        audioIndicator.animate()
            .alpha(if (active) 1f else 0f)
            .setDuration(300)
            .withStartAction { if (active) audioIndicator.visibility = VISIBLE }
            .withEndAction { if (!active) audioIndicator.visibility = GONE }
            .start()

        // Flash the slot border gold for ~600ms when audio moves to this slot,
        // even if the slot isn't currently focused — immediate switch feedback. (Fix 7)
        if (active) {
            audioFlashAnimator?.cancel()
            setBackgroundResource(R.drawable.bg_multiview_slot_focused)
            // After 600ms restore the neutral background. setSlotFocused() will
            // correct it again on the next real focus event if needed.
            audioFlashAnimator = ValueAnimator.ofInt(0, 1).apply {
                duration = 600
                addListener(object : android.animation.Animator.AnimatorListener {
                    override fun onAnimationEnd(a: android.animation.Animator) {
                        setBackgroundResource(R.drawable.bg_multiview_slot)
                    }
                    override fun onAnimationStart(a: android.animation.Animator) {}
                    override fun onAnimationCancel(a: android.animation.Animator) {}
                    override fun onAnimationRepeat(a: android.animation.Animator) {}
                })
                start()
            }
        }
    }

    fun setSlotFocused(focused: Boolean) {
        setBackgroundResource(
            if (focused) R.drawable.bg_multiview_slot_focused
            else R.drawable.bg_multiview_slot
        )

        // Update slot number badge colors
        if (focused) {
            slotNumberBadge.setTextColor(0xFFFFD700.toInt())
            slotNumberBadge.setBackgroundColor(0x33FFD700.toInt())
        } else {
            slotNumberBadge.setTextColor(Color.WHITE)
            slotNumberBadge.setBackgroundResource(R.drawable.bg_slot_number_badge)
        }

        // Update empty state colors on focus
        if (emptyIcon.visibility == VISIBLE) {
            emptyIcon.alpha = if (focused) 0.5f else 0.15f
            emptyText.setTextColor(if (focused) 0x80FFFFFF.toInt() else 0x33FFFFFF)
        }
    }

    /**
     * Visual indicator for swap mode — source slot gets gold pulsing border.
     */
    fun setSwapSource(active: Boolean) {
        if (active) {
            setBackgroundResource(R.drawable.bg_multiview_slot_swap_source)
        }
    }

    /**
     * Visual indicator for swap mode — target slots get cyan highlight border.
     */
    fun setSwapTarget(active: Boolean) {
        if (active) {
            setBackgroundResource(R.drawable.bg_multiview_slot_swap_target)
        }
    }

    /**
     * Clear swap mode visuals and restore normal background.
     */
    fun clearSwapVisuals() {
        setBackgroundResource(R.drawable.bg_multiview_slot)
    }

    /**
     * Show/hide signal lost overlay when stream fails all retries.
     */
    fun setSignalLost(lost: Boolean) {
        signalLost = lost
        renderSignalOverlay()
    }

    /**
     * A reason to show on the tile in place of "Signal Lost / Retrying...", or null to clear it.
     * Used when the tile is being held because the account has no free connection.
     */
    fun setNotice(title: String?, detail: String? = null) {
        notice = if (title == null) null else title to (detail ?: "")
        renderSignalOverlay()
    }

    private fun renderSignalOverlay() {
        val n = notice
        signalLostText.text = n?.first ?: "Signal Lost"
        retryingText.text = n?.second ?: "Retrying..."
        retryingText.textSize = if (n != null) 10f else 9f
        retryingText.setTextColor(if (n != null) 0xB3FFFFFF.toInt() else 0x66FFFFFF)
        signalLostOverlay.visibility = if (hasChannel && (signalLost || n != null)) VISIBLE else GONE
    }

    /**
     * Update health indicator dot color based on stream health.
     */
    fun setHealthIndicator(health: PlaybackHealth) {
        // The health flow covers all four tiles and is re-sent on every change: an empty tile
        // must not get its dot (or a stale "Signal Lost") back from another tile's update.
        healthDot.visibility = if (hasChannel) VISIBLE else GONE
        when (health) {
            PlaybackHealth.SMOOTH -> healthDot.setBackgroundColor(0xFF4CAF50.toInt())          // Green
            PlaybackHealth.SLIGHT_STUTTER -> healthDot.setBackgroundColor(0xFFFFEB3B.toInt())  // Yellow
            PlaybackHealth.CHOPPING -> healthDot.setBackgroundColor(0xFFFF9800.toInt())        // Orange
            PlaybackHealth.FROZEN -> healthDot.setBackgroundColor(0xFFFF5252.toInt())          // Red
            PlaybackHealth.DEAD -> healthDot.setBackgroundColor(0xFFFF5252.toInt())            // Red
        }
    }

    /**
     * Show fade mask for recovery. 150ms fade in, callback when visible.
     * @param withSpinner true for nuclear reset (shows gold loading spinner)
     * @param onVisible called when mask is fully visible — start the reset here
     */
    fun showRecoveryMask(withSpinner: Boolean = false, onVisible: (() -> Unit)? = null) {
        recoveryFadeMask.visibility = VISIBLE
        recoveryFadeMask.animate()
            // Lowered from 0.85 → 0.55 so the channel badge + pulsing LIVE dot stay
            // faintly visible during recovery. 0.85 looked like the slot was wiped.
            .alpha(0.55f)
            .setDuration(150)
            .withEndAction {
                if (withSpinner) {
                    recoverySpinner.visibility = VISIBLE
                }
                onVisible?.invoke()
            }
            .start()
    }

    /**
     * Hide fade mask after first frame renders (smooth reveal).
     * Also dismisses the channel logo shown during initial buffering (Fix 6).
     * @param durationMs fade out duration (200ms for hard reset, 300ms for nuclear)
     */
    fun hideRecoveryMask(durationMs: Long = 200) {
        recoverySpinner.visibility = GONE
        hideChannelLogo()
        recoveryFadeMask.animate()
            .alpha(0f)
            .setDuration(durationMs)
            .withEndAction {
                recoveryFadeMask.visibility = GONE
            }
            .start()
    }

    /**
     * A radio channel has no picture, so no first frame ever arrives to clear the loading mask.
     * Drop the spinner and the mask, and leave the channel logo up as the slot's picture (v5.2.4).
     */
    fun showAudioOnly() {
        recoverySpinner.visibility = GONE
        recoveryFadeMask.animate()
            .alpha(0f)
            .setDuration(200)
            .withEndAction { recoveryFadeMask.visibility = GONE }
            .start()
        // Not loaded yet: Coil's onSuccess fades it in. Hidden by an earlier recovery: bring it back.
        if (channelLogoImage.drawable != null) {
            channelLogoImage.visibility = VISIBLE
            channelLogoImage.animate().alpha(1f).setDuration(200).start()
        }
    }

    private fun updateSlotNumber() {
        slotNumberBadge.text = (slotIndex + 1).toString()
    }

    private fun startLivePulse() {
        livePulseAnimator?.cancel()
        livePulseAnimator = ObjectAnimator.ofFloat(liveDot, "alpha", 1f, 0.3f).apply {
            duration = 1500
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    private fun stopLivePulse() {
        livePulseAnimator?.cancel()
        livePulseAnimator = null
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopLivePulse()
        audioFlashAnimator?.cancel()
        audioFlashAnimator = null
    }
}
