/*
 * Copyright (C) 2017 Moez Bhatti <moez.bhatti@gmail.com>
 *
 * This file is part of QKSMS.
 *
 * QKSMS is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * QKSMS is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with QKSMS.  If not, see <http://www.gnu.org/licenses/>.
 */
package dev.octoshrimpy.quik.feature.settings

import android.animation.ObjectAnimator
import android.app.TimePickerDialog
import android.content.Context
import android.os.Build
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import com.bluelinelabs.conductor.RouterTransaction
import com.google.android.material.snackbar.Snackbar
import com.jakewharton.rxbinding2.view.clicks
import com.jakewharton.rxbinding2.view.longClicks
import com.uber.autodispose.android.lifecycle.scope
import com.uber.autodispose.autoDisposable
import dev.octoshrimpy.quik.BuildConfig
import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.common.MenuItem
import dev.octoshrimpy.quik.common.QkChangeHandler
import dev.octoshrimpy.quik.common.QkDialog
import dev.octoshrimpy.quik.common.base.QkController
import dev.octoshrimpy.quik.common.util.Colors
import dev.octoshrimpy.quik.common.util.extensions.animateLayoutChanges
import dev.octoshrimpy.quik.common.util.extensions.setBackgroundTint
import dev.octoshrimpy.quik.common.util.extensions.setVisible
import dev.octoshrimpy.quik.common.widget.PreferenceView
import dev.octoshrimpy.quik.common.widget.TextInputDialog
import dev.octoshrimpy.quik.databinding.SettingsControllerBinding
import dev.octoshrimpy.quik.feature.settings.about.AboutController
import dev.octoshrimpy.quik.feature.settings.swipe.SwipeActionsController
import dev.octoshrimpy.quik.feature.themepicker.ThemePickerController
import dev.octoshrimpy.quik.injection.appComponent
import dev.octoshrimpy.quik.repository.SyncRepository
import dev.octoshrimpy.quik.util.Preferences
import io.reactivex.Observable
import io.reactivex.subjects.PublishSubject
import io.reactivex.subjects.Subject
import javax.inject.Inject

class SettingsController : QkController<SettingsControllerBinding, SettingsView, SettingsState, SettingsPresenter>(), SettingsView {

    override fun inflateBinding(inflater: LayoutInflater, container: ViewGroup): SettingsControllerBinding =
        SettingsControllerBinding.inflate(inflater, container, false)

    @Inject lateinit var context: Context
    @Inject lateinit var colors: Colors
    @Inject lateinit var nightModeDialog: QkDialog
    @Inject lateinit var textSizeDialog: QkDialog
    @Inject lateinit var sendDelayDialog: QkDialog
    @Inject lateinit var mmsSizeDialog: QkDialog
    @Inject lateinit var messageLinkHandlingDialog: QkDialog

    @Inject override lateinit var presenter: SettingsPresenter

    private val signatureDialog: TextInputDialog by lazy {
        TextInputDialog(activity!!, context.getString(R.string.settings_signature_title), signatureSubject::onNext)
    }

    private val viewQksmsPlusSubject: Subject<Unit> = PublishSubject.create()
    private val startTimeSelectedSubject: Subject<Pair<Int, Int>> = PublishSubject.create()
    private val endTimeSelectedSubject: Subject<Pair<Int, Int>> = PublishSubject.create()
    private val signatureSubject: Subject<String> = PublishSubject.create()

    private val progressAnimator by lazy { ObjectAnimator.ofInt(binding.syncingProgress, "progress", 0, 0) }

    init {
        appComponent.inject(this)
        retainViewMode = RetainViewMode.RETAIN_DETACH

    }

    override fun onViewCreated() {
        binding.textoContactsSettings.setOnClickListener { activity?.let { it.startActivity(android.content.Intent(it, dev.texto.privacy.ContactDirectoryActivity::class.java)) } }
        binding.textoBinSettings.setOnClickListener { activity?.let { dev.texto.privacy.PrivacyGate.openBin(it) } }

        binding.textoPrivacySettings.setOnClickListener {
            activity?.let { it.startActivity(android.content.Intent(it, dev.texto.privacy.ProtectionActivity::class.java)) }
        }
        val dialing = com.google.android.material.button.MaterialButton(binding.root.context).apply {
            setIconResource(R.drawable.ic_call_white_24dp)
            id = R.id.textoDialingSettings
            text = dev.texto.privacy.PhoneDialing.summary(context); isAllCaps = false
            setOnClickListener { dev.texto.privacy.PhoneDialing.settings(context) { text = dev.texto.privacy.PhoneDialing.summary(context) } }
        }
        binding.preferences.addView(dialing, 1)
        binding.preferences.addView(com.google.android.material.button.MaterialButton(binding.root.context).apply {
            setIconResource(R.drawable.ic_palette_black_24dp)
            id = R.id.textoNavigationSettings; text = "Themes, cards & navigation"; isAllCaps = false
            setOnClickListener { activity?.let { it.startActivity(android.content.Intent(it, dev.texto.privacy.ThemesActivity::class.java)) } }
        })
        binding.preferences.addView(com.google.android.material.button.MaterialButton(binding.root.context).apply {
            setIconResource(R.drawable.ic_message_black_24dp)
            id = R.id.textoGroupsSettings; text = "SMS groups & carrier ads"; isAllCaps = false
            setOnClickListener { activity?.let { showGroupsSettingsDialog(it) } }
        })
        binding.preferences.addView(com.google.android.material.button.MaterialButton(binding.root.context).apply {
            setIconResource(R.drawable.ic_sync_black_24dp)
            id = R.id.textoUpdatesSettings; text = "App updates (GitHub)"; isAllCaps = false
            setOnClickListener { activity?.let { showUpdatesDialog(it) } }
        })
        binding.preferences.addView(com.google.android.material.button.MaterialButton(binding.root.context).apply {
            setIconResource(R.drawable.ic_texto_privacy)
            id = R.id.textoPermissionsSettings; text = "Permissions & OEM health"; isAllCaps = false
            setOnClickListener { activity?.let { dev.texto.privacy.PermissionsHealthManager.showDialog(it) { updateTextoSummaries() } } }
        })
        binding.preferences.addView(com.google.android.material.button.MaterialButton(binding.root.context).apply {
            setIconResource(R.drawable.ic_people_black_24dp)
            id = R.id.textoContactShareSettings; text = "Share contacts as"; isAllCaps = false
            setOnClickListener { activity?.let { showContactShareModeDialog(it) } }
        })
        dev.texto.privacy.TextoAppearance.styleSettingsCard(dialing)
        binding.preferences.layoutTransition = null
        listOf(binding.textoPrivacySettings, binding.textoContactsSettings, binding.textoBinSettings).forEach {
            dev.texto.privacy.TextoAppearance.styleSettingsCard(it)
        }

        dev.texto.privacy.SettingsSections.organize(binding.preferences)
        updateTextoSummaries()

        when (Build.VERSION.SDK_INT >= 29) {
            true -> nightModeDialog.adapter.setData(R.array.night_modes)
            false -> nightModeDialog.adapter.data = context.resources.getStringArray(R.array.night_modes)
                    .mapIndexed { index, title -> MenuItem(title, index) }
                    .drop(1)
        }
        textSizeDialog.adapter.setData(R.array.text_sizes)
        sendDelayDialog.adapter.setData(R.array.delayed_sending_labels)
        mmsSizeDialog.adapter.setData(R.array.mms_sizes, R.array.mms_sizes_ids)
        messageLinkHandlingDialog.adapter.setData(R.array.messageLinkHandlings, R.array.messageLinkHandling_ids)

        binding.about.summary = context.getString(R.string.settings_version, BuildConfig.VERSION_NAME)
    }

    private fun updateTextoSummaries() {
        val ctx = binding.root.context
        val appearance = dev.texto.privacy.TextoAppearance.prefs(ctx)
        val finish = when (appearance.getString("card_finish", "tonal")) {
            "none" -> "No cards"
            "gradient" -> "Aurora gradient"
            "glass" -> "Frosted glass"
            "amoled" -> "AMOLED outline"
            "oled_tinted" -> "OLED tinted"
            "pastel" -> "Pastel"
            "duotone" -> "Two-tone"
            "bold" -> "Bold outline"
            "contrast" -> "High contrast"
            "outlined" -> "Outlined"
            "neutral" -> "Neutral"
            else -> "Tonal cards"
        }
        val preset = appearance.getString("skin_preset", null)
        binding.preferences.findViewById<com.google.android.material.button.MaterialButton>(R.id.textoNavigationSettings)?.text =
            "Themes, cards & navigation  ·  ${preset ?: finish}"
        binding.preferences.findViewById<com.google.android.material.button.MaterialButton>(R.id.textoDialingSettings)?.text =
            dev.texto.privacy.PhoneDialing.summary(ctx)
        val groupState = buildList {
            if (!dev.texto.privacy.SmsGroups.tabsVisible(ctx)) add("Tabs hidden")
            else {
                if (dev.texto.privacy.SmsGroups.autoEnabled(ctx)) add("Auto")
                if (dev.texto.privacy.SmsGroups.carrierAdsEnabled(ctx)) add("Carrier ads")
                if (!dev.texto.privacy.SmsGroups.showAllTab(ctx)) add("No 'All' tab")
            }
        }.ifEmpty { listOf("Manual") }.joinToString(" · ")
        binding.preferences.findViewById<com.google.android.material.button.MaterialButton>(R.id.textoGroupsSettings)?.text =
            "SMS groups & carrier ads  ·  $groupState"
        val autoUpdate = if (dev.texto.privacy.GitHubUpdater.autoCheckEnabled(ctx)) "Auto-check on" else "Manual"
        binding.preferences.findViewById<com.google.android.material.button.MaterialButton>(R.id.textoUpdatesSettings)?.text =
            "App updates (GitHub)  ·  v${BuildConfig.VERSION_NAME} · $autoUpdate"
        binding.preferences.findViewById<com.google.android.material.button.MaterialButton>(R.id.textoPermissionsSettings)?.text =
            "Permissions & OEM health  ·  ${dev.texto.privacy.PermissionsHealthManager.summary(ctx)}"
        val shareModeLabel = when (appearance.getString("share_contact_mode", "ask")) {
            "sms" -> "Plain SMS text"
            "mms" -> "MMS contact card (vCard)"
            else -> "Ask every time"
        }
        binding.preferences.findViewById<com.google.android.material.button.MaterialButton>(R.id.textoContactShareSettings)?.text =
            "Share contacts as  ·  $shareModeLabel"
        val policy = dev.texto.privacy.TextoPolicy(ctx)
        binding.textoPrivacySettings.text =
            "Privacy & protection  ·  ${if (policy.hasPin()) "PIN active" else "Set up PIN"}"
    }

    private fun showContactShareModeDialog(host: android.app.Activity) {
        val prefs = dev.texto.privacy.TextoAppearance.prefs(host)
        val keys = arrayOf("ask", "sms", "mms")
        val labels = arrayOf("Ask every time", "Plain SMS text", "MMS contact card (vCard)")
        val selected = keys.indexOf(prefs.getString("share_contact_mode", "ask")).coerceAtLeast(0)
        dev.texto.privacy.TextoDialogs.builder(host)
            .setTitle("Share contacts as")
            .setSingleChoiceItems(labels, selected) { d, which ->
                prefs.edit().putString("share_contact_mode", keys[which]).apply()
                d.dismiss()
                updateTextoSummaries()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showGroupsSettingsDialog(host: android.app.Activity) {
        val tabsOn = dev.texto.privacy.SmsGroups.tabsVisible(host)
        val showAll = dev.texto.privacy.SmsGroups.showAllTab(host)
        val autoOn = dev.texto.privacy.SmsGroups.autoEnabled(host)
        val carrierOn = dev.texto.privacy.SmsGroups.carrierAdsEnabled(host)
        val floatingArchiveOn = dev.texto.privacy.TextoAppearance.prefs(host).getBoolean("show_floating_archive", true)
        val deletedCount = dev.texto.privacy.SmsGroups.deletedGroups(host).size

        val options = mutableListOf<Pair<String, () -> Unit>>(
            (if (floatingArchiveOn) "Hide floating Archive button" else "Show floating Archive button") to {
                dev.texto.privacy.TextoAppearance.prefs(host).edit()
                    .putBoolean("show_floating_archive", !floatingArchiveOn)
                    .apply()
                updateTextoSummaries()
            },
            (if (tabsOn) "Hide group tabs bar" else "Show group tabs bar") to {
                dev.texto.privacy.SmsGroups.setTabsVisible(host, !tabsOn)
                updateTextoSummaries()
            },
            (if (showAll) "Hide \"All\" group tab" else "Show \"All\" group tab") to {
                dev.texto.privacy.SmsGroups.setShowAllTab(host, !showAll)
                updateTextoSummaries()
            },
            (if (autoOn) "Disable automatic smart groups" else "Enable automatic smart groups") to {
                dev.texto.privacy.SmsGroups.setAutoEnabled(host, !autoOn)
                updateTextoSummaries()
            },
            (if (carrierOn) "Disable Carrier & Ads auto-filter" else "Enable Carrier & Ads auto-filter") to {
                dev.texto.privacy.SmsGroups.setCarrierAdsEnabled(host, !carrierOn)
                updateTextoSummaries()
            }
        )
        if (deletedCount > 0) {
            options += "Restore all deleted groups ($deletedCount)" to {
                dev.texto.privacy.SmsGroups.restoreAllDeletedGroups(host)
                android.widget.Toast.makeText(host, "Restored all deleted groups", android.widget.Toast.LENGTH_SHORT).show()
                updateTextoSummaries()
            }
        }
        options += "Reset manual group assignments" to {
            dev.texto.privacy.SmsGroups.clearAllManualAssignments(host)
            android.widget.Toast.makeText(host, "Manual group assignments reset", android.widget.Toast.LENGTH_SHORT).show()
        }

        dev.texto.privacy.TextoDialogs.builder(host)
            .setTitle("SMS groups & carrier ads")
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showUpdatesDialog(host: android.app.Activity) {
        val autoOn = dev.texto.privacy.GitHubUpdater.autoCheckEnabled(host)
        val items = arrayOf(
            "Check for updates now (GitHub)",
            if (autoOn) "Turn off automatic daily update checks" else "Turn on automatic daily update checks"
        )
        dev.texto.privacy.TextoDialogs.builder(host)
            .setTitle("App updates · v${BuildConfig.VERSION_NAME}")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> dev.texto.privacy.GitHubUpdater.checkNow(host, silent = false)
                    1 -> {
                        dev.texto.privacy.GitHubUpdater.setAutoCheckEnabled(host, !autoOn)
                        updateTextoSummaries()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onAttach(view: View) {
        super.onAttach(view)
        presenter.bindIntents(this)
        setTitle(R.string.title_settings)
        showBackButton(true)
        updateTextoSummaries()
    }

    override fun preferenceClicks(): Observable<PreferenceView> = (0 until binding.preferences.childCount)
            .map { index -> binding.preferences.getChildAt(index) }
            .mapNotNull { view -> view as? PreferenceView }
            .map { preference -> preference.clicks().map { preference } }
            .let { preferences -> Observable.merge(preferences) }

    override fun aboutLongClicks(): Observable<*> = binding.about.longClicks()

    override fun viewQksmsPlusClicks(): Observable<*> = viewQksmsPlusSubject

    override fun nightModeSelected(): Observable<Int> = nightModeDialog.adapter.menuItemClicks

    override fun nightStartSelected(): Observable<Pair<Int, Int>> = startTimeSelectedSubject

    override fun nightEndSelected(): Observable<Pair<Int, Int>> = endTimeSelectedSubject

    override fun textSizeSelected(): Observable<Int> = textSizeDialog.adapter.menuItemClicks

    override fun sendDelaySelected(): Observable<Int> = sendDelayDialog.adapter.menuItemClicks

    override fun signatureChanged(): Observable<String> = signatureSubject

    override fun mmsSizeSelected(): Observable<Int> = mmsSizeDialog.adapter.menuItemClicks

    override fun messageLinkHandlingSelected(): Observable<Int> = messageLinkHandlingDialog.adapter.menuItemClicks

    override fun render(state: SettingsState) {
        binding.theme.findViewById<View>(R.id.themePreview)?.setBackgroundTint(state.theme)
        binding.night.summary = state.nightModeSummary
        nightModeDialog.adapter.selectedItem = state.nightModeId
        binding.nightStart.setVisible(state.nightModeId == Preferences.NIGHT_MODE_AUTO)
        binding.nightStart.summary = state.nightStart
        binding.nightEnd.setVisible(state.nightModeId == Preferences.NIGHT_MODE_AUTO)
        binding.nightEnd.summary = state.nightEnd

        binding.black.setVisible(state.nightModeId != Preferences.NIGHT_MODE_OFF)
        binding.black.checkbox?.isChecked = state.black

        binding.autoEmoji.checkbox?.isChecked = state.autoEmojiEnabled

        binding.delayed.summary = state.sendDelaySummary
        sendDelayDialog.adapter.selectedItem = state.sendDelayId

        binding.delivery.checkbox?.isChecked = state.deliveryEnabled

        binding.unreadAtTop.checkbox?.isChecked = state.unreadAtTopEnabled

        binding.signature.summary = state.signature.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.settings_signature_summary)

        binding.textSize.summary = state.textSizeSummary
        textSizeDialog.adapter.selectedItem = state.textSizeId

        binding.autoColor.checkbox?.isChecked = state.autoColor

        binding.systemFont.checkbox?.isChecked = state.systemFontEnabled

        binding.showStt.checkbox?.isChecked = state.showStt

        binding.unicode.checkbox?.isChecked = state.stripUnicodeEnabled
        binding.mobileOnly.checkbox?.isChecked = state.mobileOnly

        binding.longAsMms.checkbox?.isChecked = state.longAsMms

        binding.mmsSize.summary = state.maxMmsSizeSummary
        mmsSizeDialog.adapter.selectedItem = state.maxMmsSizeId

        binding.messsageLinkHandling.summary = state.messageLinkHandlingSummary
        messageLinkHandlingDialog.adapter.selectedItem = state.messageLinkHandlingId

        binding.disableScreenshots.checkbox?.isChecked = state.disableScreenshotsEnabled

        when (state.syncProgress) {
            is SyncRepository.SyncProgress.Idle -> binding.syncingProgress.isVisible = false

            is SyncRepository.SyncProgress.Running -> {
                binding.syncingProgress.isVisible = true
                binding.syncingProgress.max = state.syncProgress.max
                progressAnimator.apply { setIntValues(binding.syncingProgress.progress, state.syncProgress.progress) }.start()
                binding.syncingProgress.isIndeterminate = state.syncProgress.indeterminate
            }

            is SyncRepository.SyncProgress.ParsingEmojis -> {
                binding.syncingProgress.isVisible = true
                binding.syncingProgress.max = state.syncProgress.max
                progressAnimator.apply { setIntValues(binding.syncingProgress.progress, state.syncProgress.progress) }.start()
                binding.syncingProgress.isIndeterminate = state.syncProgress.indeterminate
            }
        }
    }

    override fun showQksmsPlusSnackbar() {
        view?.run {
            Snackbar.make(binding.contentView, R.string.toast_qksms_plus, Snackbar.LENGTH_LONG).run {
                setAction(R.string.button_more) { viewQksmsPlusSubject.onNext(Unit) }
                setActionTextColor(colors.theme().theme)
                show()
            }
        }
    }

    // TODO change this to a PopupWindow
    override fun showNightModeDialog() = nightModeDialog.show(activity!!)

    override fun showStartTimePicker(hour: Int, minute: Int) {
        TimePickerDialog(activity, { _, newHour, newMinute ->
            startTimeSelectedSubject.onNext(Pair(newHour, newMinute))
        }, hour, minute, DateFormat.is24HourFormat(activity)).show()
    }

    override fun showEndTimePicker(hour: Int, minute: Int) {
        TimePickerDialog(activity, { _, newHour, newMinute ->
            endTimeSelectedSubject.onNext(Pair(newHour, newMinute))
        }, hour, minute, DateFormat.is24HourFormat(activity)).show()
    }

    override fun showTextSizePicker() = textSizeDialog.show(activity!!)

    override fun showDelayDurationDialog() = sendDelayDialog.show(activity!!)

    override fun showSignatureDialog(signature: String) = signatureDialog.setText(signature).show()

    override fun showMmsSizePicker() = mmsSizeDialog.show(activity!!)

    override fun showMessageLinkHandlingDialogPicker() = messageLinkHandlingDialog.show(activity!!)

    override fun showSwipeActions() {
        router.pushController(RouterTransaction.with(SwipeActionsController())
                .pushChangeHandler(QkChangeHandler())
                .popChangeHandler(QkChangeHandler()))
    }

    override fun showThemePicker() {
        activity?.let { it.startActivity(android.content.Intent(it, dev.texto.privacy.ThemesActivity::class.java)) }
    }

    override fun showAbout() {
        router.pushController(RouterTransaction.with(AboutController())
                .pushChangeHandler(QkChangeHandler())
                .popChangeHandler(QkChangeHandler()))
    }

}
