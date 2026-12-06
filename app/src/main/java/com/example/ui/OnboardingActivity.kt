package com.example.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.data.SettingsRepository
import com.example.databinding.ActivityOnboardingBinding
import com.example.engine.RideAnalyzer
import com.example.model.DriverSettings
import com.example.model.RideOffer
import com.example.model.RideVerdict
import com.example.service.AccessibilityStatusHelper
import com.example.service.DetectedRideAnalysis
import com.example.service.HapticFeedbackHelper
import com.example.service.MonitoringNotificationHelper
import com.example.service.OverlayPermissionHelper
import com.example.service.OverlayService
import com.example.service.RideMonitorState
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch

/**
 * Onboarding guiado e interativo em 3 etapas:
 * 1. Simulação interativa do Semáforo
 * 2. Permissões rápidas (Notificações + Card Flutuante com teste ao vivo)
 * 3. Leitor automático (Acessibilidade + desbloqueio Android 13+ e Modo Banco)
 */
class OnboardingActivity : AppCompatActivity() {

    companion object {
        private const val TOTAL_STEPS = 3
        private const val EXTRA_LAUNCH_MAIN_ON_FINISH = "extra_launch_main_on_finish"

        fun createIntent(
            context: Context,
            launchMainOnFinish: Boolean = true
        ): Intent {
            return Intent(context, OnboardingActivity::class.java).apply {
                putExtra(EXTRA_LAUNCH_MAIN_ON_FINISH, launchMainOnFinish)
            }
        }
    }

    private lateinit var binding: ActivityOnboardingBinding
    private lateinit var settingsRepository: SettingsRepository
    private var currentStep = 0
    private var previousGrantedCount = -1

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshPermissionBadges(playFeedbackIfImproved = true)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val msgRes = if (granted) {
            if (AccessibilityStatusHelper.isServiceEnabled(this)) {
                MonitoringNotificationHelper.showMonitoringNotification(this)
            }
            R.string.msg_notifications_granted
        } else {
            R.string.msg_notifications_denied
        }
        Toast.makeText(this, msgRes, Toast.LENGTH_SHORT).show()
        refreshPermissionBadges(playFeedbackIfImproved = true)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settingsRepository = SettingsRepository(applicationContext)
        applyEdgeToEdgeInsets()
        setupListeners()
        setupBackNavigation()
        observeServiceConnection()
        renderStep()
        refreshPermissionBadges(playFeedbackIfImproved = false)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionBadges(playFeedbackIfImproved = previousGrantedCount >= 0)
    }

    private fun observeServiceConnection() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                RideMonitorState.isServiceConnected.collect {
                    refreshPermissionBadges(playFeedbackIfImproved = true)
                }
            }
        }
    }

    private fun applyEdgeToEdgeInsets() {
        val baseHorizontal = resources.getDimensionPixelSize(R.dimen.spacing_medium_fallback)
        ViewCompat.setOnApplyWindowInsetsListener(binding.onboardingContainer) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.updatePadding(
                left = baseHorizontal + systemBars.left,
                top = baseHorizontal + systemBars.top,
                right = baseHorizontal + systemBars.right,
                bottom = baseHorizontal + systemBars.bottom
            )
            insets
        }
    }

    private fun setupListeners() {
        binding.btnOnboardingSkip.setOnClickListener {
            completeOnboarding()
        }

        binding.btnOnboardingBack.setOnClickListener {
            if (currentStep > 0) {
                currentStep--
                renderStep()
            }
        }

        binding.btnOnboardingNext.setOnClickListener {
            if (currentStep < TOTAL_STEPS - 1) {
                currentStep++
                renderStep()
            } else {
                completeOnboarding()
            }
        }

        binding.chipGroupOnboardingPreview.setOnCheckedStateChangeListener { _, checkedIds ->
            val selectedId = checkedIds.firstOrNull() ?: R.id.chipPreviewGood
            renderInteractivePreview(selectedId)
        }

        binding.btnOnboardingAllowNotifications.setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        binding.btnOnboardingOpenOverlay.setOnClickListener {
            try {
                overlayPermissionLauncher.launch(
                    OverlayPermissionHelper.createOverlayPermissionIntent(this)
                )
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(
                    this,
                    R.string.error_open_overlay_settings,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        binding.btnOnboardingTestOverlay.setOnClickListener {
            launchSampleOverlayFromOnboarding()
        }

        binding.btnOnboardingOpenAccessibility.setOnClickListener {
            try {
                startActivity(AccessibilityStatusHelper.createAccessibilitySettingsIntent())
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(
                    this,
                    R.string.error_open_accessibility_settings,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        binding.btnOnboardingOpenAppInfo.setOnClickListener {
            try {
                startActivity(AccessibilityStatusHelper.createAppDetailsSettingsIntent(this))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(
                    this,
                    R.string.error_open_app_settings,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun launchSampleOverlayFromOnboarding() {
        if (!OverlayPermissionHelper.hasOverlayPermission(this)) {
            Toast.makeText(this, R.string.msg_overlay_permission_required, Toast.LENGTH_SHORT).show()
            return
        }
        val sampleOffer = RideOffer(
            fare = 30.0,
            pickupKm = 1.0,
            pickupMin = 3.0,
            tripKm = 9.0,
            tripMin = 22.0,
            passengerRating = 4.92
        )
        val analysis = RideAnalyzer().analyze(sampleOffer, DriverSettings())
        RideMonitorState.updateDetectedRide(
            DetectedRideAnalysis(
                app = null,
                offer = sampleOffer,
                analysis = analysis
            )
        )
        OverlayService.startOrUpdate(this)
    }

    private fun renderInteractivePreview(checkedChipId: Int) {
        val (bgRes, accentRes, textRes, iconRes, titleRes, metricsRes) = when (checkedChipId) {
            R.id.chipPreviewMedium -> PreviewStyle(
                R.color.verdict_caution_bg,
                R.color.verdict_caution_accent,
                R.color.verdict_caution_text,
                R.drawable.ic_traffic_caution,
                R.string.verdict_caution_title,
                R.string.onboarding_preview_medium_metrics
            )
            R.id.chipPreviewBad -> PreviewStyle(
                R.color.verdict_reject_bg,
                R.color.verdict_reject_accent,
                R.color.verdict_reject_text,
                R.drawable.ic_traffic_reject,
                R.string.verdict_reject_title,
                R.string.onboarding_preview_bad_metrics
            )
            else -> PreviewStyle(
                R.color.verdict_accept_bg,
                R.color.verdict_accept_accent,
                R.color.verdict_accept_text,
                R.drawable.ic_traffic_accept,
                R.string.verdict_accept_title,
                R.string.onboarding_preview_good_metrics
            )
        }
        val textColor = ContextCompat.getColor(this, textRes)
        binding.cardOnboardingPreview.setCardBackgroundColor(ContextCompat.getColor(this, bgRes))
        binding.cardOnboardingPreview.strokeColor = ContextCompat.getColor(this, accentRes)
        binding.ivOnboardingPreviewIcon.setImageResource(iconRes)
        binding.tvOnboardingPreviewTitle.setText(titleRes)
        binding.tvOnboardingPreviewTitle.setTextColor(textColor)
        binding.tvOnboardingPreviewMetrics.setText(metricsRes)
        binding.tvOnboardingPreviewMetrics.setTextColor(textColor)
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (currentStep > 0) {
                        currentStep--
                        renderStep()
                    } else {
                        completeOnboarding()
                    }
                }
            }
        )
    }

    private fun renderStep() {
        binding.viewFlipperOnboarding.displayedChild = currentStep
        binding.tvOnboardingStepIndicator.text = getString(
            R.string.onboarding_step_indicator_format,
            currentStep + 1
        )

        val activeColor = ContextCompat.getColor(this, R.color.md_theme_secondary)
        val inactiveColor = ContextCompat.getColor(this, R.color.md_theme_outlineVariant)
        binding.viewIndicatorStep1.setBackgroundColor(if (currentStep >= 0) activeColor else inactiveColor)
        binding.viewIndicatorStep2.setBackgroundColor(if (currentStep >= 1) activeColor else inactiveColor)
        binding.viewIndicatorStep3.setBackgroundColor(if (currentStep >= 2) activeColor else inactiveColor)

        binding.btnOnboardingBack.visibility = if (currentStep == 0) View.INVISIBLE else View.VISIBLE
        binding.btnOnboardingSkip.visibility = if (currentStep == TOTAL_STEPS - 1) View.INVISIBLE else View.VISIBLE
        updateNextButtonLabel()
    }

    private fun updateNextButtonLabel() {
        val allGranted = AccessibilityStatusHelper.grantedPermissionsCount(this) == 3
        binding.btnOnboardingNext.setText(
            when {
                currentStep < TOTAL_STEPS - 1 -> R.string.action_onboarding_next
                allGranted -> R.string.action_onboarding_finish_ready
                else -> R.string.action_onboarding_finish
            }
        )
    }

    private fun refreshPermissionBadges(playFeedbackIfImproved: Boolean) {
        val notifGranted = MonitoringNotificationHelper.hasNotificationPermission(this)
        styleStatusCard(
            granted = notifGranted,
            card = binding.cardOnboardingNotifStatus,
            icon = binding.ivOnboardingNotifBadge,
            label = binding.tvOnboardingNotifStatus,
            okTextRes = R.string.onboarding_notif_status_ok,
            pendingTextRes = R.string.onboarding_notif_status_pending,
            pendingIconRes = R.drawable.ic_notifications,
            secondaryText = binding.tvOnboardingNotificationHint
        )
        binding.btnOnboardingAllowNotifications.visibility =
            if (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                View.VISIBLE
            } else {
                View.GONE
            }

        val overlayGranted = OverlayPermissionHelper.hasOverlayPermission(this)
        styleStatusCard(
            granted = overlayGranted,
            card = binding.cardOnboardingOverlayStatus,
            icon = binding.ivOnboardingOverlayBadge,
            label = binding.tvOnboardingOverlayStatus,
            okTextRes = R.string.onboarding_step3_status_ok,
            pendingTextRes = R.string.onboarding_step3_status_pending,
            pendingIconRes = R.drawable.ic_layers,
            secondaryText = binding.tvOnboardingOverlayHint
        )
        binding.btnOnboardingOpenOverlay.visibility = if (overlayGranted) View.GONE else View.VISIBLE
        binding.btnOnboardingTestOverlay.visibility = if (overlayGranted) View.VISIBLE else View.GONE

        val accessibilityActive = AccessibilityStatusHelper.isServiceEnabled(this)
        styleStatusCard(
            granted = accessibilityActive,
            card = binding.cardOnboardingAccessibilityStatus,
            icon = binding.ivOnboardingAccessibilityBadge,
            label = binding.tvOnboardingAccessibilityStatus,
            okTextRes = R.string.onboarding_step2_status_ok,
            pendingTextRes = R.string.onboarding_step2_status_pending,
            pendingIconRes = R.drawable.ic_accessibility
        )

        val grantedCount = AccessibilityStatusHelper.grantedPermissionsCount(this)
        binding.tvOnboardingPermissionsCount.text = getString(
            R.string.onboarding_permissions_count_format,
            grantedCount
        )
        if (playFeedbackIfImproved && previousGrantedCount in 0 until grantedCount) {
            HapticFeedbackHelper.vibrateForVerdict(this, RideVerdict.ACCEPT)
        }
        previousGrantedCount = grantedCount
        updateNextButtonLabel()
    }

    private fun styleStatusCard(
        granted: Boolean,
        card: MaterialCardView,
        icon: ImageView,
        label: TextView,
        okTextRes: Int,
        pendingTextRes: Int,
        pendingIconRes: Int,
        secondaryText: TextView? = null
    ) {
        val bgRes = if (granted) R.color.verdict_accept_bg else R.color.verdict_caution_bg
        val accentRes = if (granted) R.color.verdict_accept_accent else R.color.verdict_caution_accent
        val textRes = if (granted) R.color.verdict_accept_text else R.color.verdict_caution_text

        val textColor = ContextCompat.getColor(this, textRes)
        card.setCardBackgroundColor(ContextCompat.getColor(this, bgRes))
        card.strokeColor = ContextCompat.getColor(this, accentRes)
        icon.setImageResource(if (granted) R.drawable.ic_check_circle else pendingIconRes)
        icon.setColorFilter(textColor)
        label.setTextColor(textColor)
        label.setText(if (granted) okTextRes else pendingTextRes)
        secondaryText?.setTextColor(textColor)
    }

    private fun completeOnboarding() {
        lifecycleScope.launch {
            runCatching {
                settingsRepository.setOnboardingCompleted(true)
            }
            val launchMain = intent.getBooleanExtra(EXTRA_LAUNCH_MAIN_ON_FINISH, true)
            if (launchMain) {
                startActivity(
                    Intent(this@OnboardingActivity, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                )
            }
            finish()
        }
    }

    private data class PreviewStyle(
        val bgRes: Int,
        val accentRes: Int,
        val textRes: Int,
        val iconRes: Int,
        val titleRes: Int,
        val metricsRes: Int
    )
}
