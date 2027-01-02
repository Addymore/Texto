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
package dev.octoshrimpy.quik.feature.main

import android.Manifest
import android.animation.ObjectAnimator
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AlertDialog
import androidx.core.app.ActivityCompat
import androidx.core.view.GravityCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.ItemTouchHelper
import com.google.android.material.snackbar.Snackbar
import com.jakewharton.rxbinding2.view.clicks
import com.jakewharton.rxbinding2.widget.textChanges
import com.uber.autodispose.android.lifecycle.scope
import com.uber.autodispose.autoDisposable
import dagger.android.AndroidInjection
import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.common.ExternalNavigator
import dev.octoshrimpy.quik.common.androidxcompat.drawerOpen
import dev.octoshrimpy.quik.common.base.QkThemedActivity
import dev.octoshrimpy.quik.common.util.extensions.autoScrollToStart
import dev.octoshrimpy.quik.common.util.extensions.dismissKeyboard
import dev.octoshrimpy.quik.common.util.extensions.resolveThemeColor
import dev.octoshrimpy.quik.common.util.extensions.scrapViews
import dev.octoshrimpy.quik.common.util.extensions.setBackgroundTint
import dev.octoshrimpy.quik.common.util.extensions.setTint
import dev.octoshrimpy.quik.common.util.extensions.setVisible
import dev.octoshrimpy.quik.common.widget.TextInputDialog
import dev.octoshrimpy.quik.feature.blocking.BlockingDialog
import dev.octoshrimpy.quik.databinding.MainActivityBinding
import dev.octoshrimpy.quik.databinding.MainPermissionHintBinding
import dev.octoshrimpy.quik.databinding.MainSyncingBinding
import dev.octoshrimpy.quik.feature.changelog.ChangelogDialog
import dev.octoshrimpy.quik.feature.conversations.ConversationItemTouchCallback
import dev.octoshrimpy.quik.feature.conversations.ConversationsAdapter
import dev.octoshrimpy.quik.manager.ChangelogManager
import dev.octoshrimpy.quik.repository.SyncRepository
import io.reactivex.Observable
import io.reactivex.disposables.CompositeDisposable
import io.reactivex.subjects.PublishSubject
import io.reactivex.subjects.Subject
import javax.inject.Inject

class MainActivity : QkThemedActivity(), MainView {

    @Inject lateinit var blockingDialog: BlockingDialog
    @Inject lateinit var disposables: CompositeDisposable
    @Inject lateinit var externalNavigator: ExternalNavigator
    @Inject lateinit var conversationsAdapter: ConversationsAdapter
    @Inject lateinit var drawerBadgesExperiment: DrawerBadgesExperiment
    @Inject lateinit var searchAdapter: SearchAdapter
    @Inject lateinit var itemTouchCallback: ConversationItemTouchCallback
    @Inject lateinit var viewModelFactory: ViewModelProvider.Factory

    private lateinit var binding: MainActivityBinding
    private lateinit var snackbarBinding: MainPermissionHintBinding
    private lateinit var syncingBinding: MainSyncingBinding

    override val onNewIntentIntent: Subject<Intent> = PublishSubject.create()
    override val activityResumedIntent: Subject<Boolean> = PublishSubject.create()
    override val queryChangedIntent by lazy { binding.toolbarSearch.textChanges() }
    override val composeIntent by lazy { binding.compose.clicks() }
    override val drawerToggledIntent: Observable<Boolean> by lazy {
        binding.drawerLayout.drawerOpen(Gravity.START)
    }
    override val homeIntent: Subject<Unit> = PublishSubject.create()
    override val navigationIntent: Observable<NavItem> by lazy {
        Observable.merge(listOf(
                backPressedSubject,
                binding.drawer.inbox.clicks().map { NavItem.INBOX },
                binding.drawer.archived.clicks().map { NavItem.ARCHIVED },
                binding.drawer.backup.clicks().map { NavItem.BACKUP },
                binding.drawer.scheduled.clicks().map { NavItem.SCHEDULED },
                binding.drawer.blocking.clicks().map { NavItem.BLOCKING },
                binding.drawer.messageUtils.clicks().map { NavItem.MESSAGE_UTILS },
                binding.drawer.settings.clicks().map { NavItem.SETTINGS },
                binding.drawer.about.clicks().map { NavItem.ABOUT },
//                plus.clicks().map { NavItem.PLUS },
//                help.clicks().map { NavItem.HELP },
                binding.drawer.invite.clicks().map { NavItem.INVITE }))
    }
    override val optionsItemIntent: Subject<Int> = PublishSubject.create()
//    override val plusBannerIntent by lazy { plusBanner.clicks() }
    override val dismissRatingIntent by lazy { binding.drawer.rateDismiss.clicks() }
    override val rateIntent by lazy { binding.drawer.rateOkay.clicks() }
    override val conversationsSelectedIntent by lazy { conversationsAdapter.selectionChanges }
    override val confirmDeleteIntent: Subject<List<Long>> = PublishSubject.create()
    override val renameConversationIntent: Subject<String> = PublishSubject.create()
    override val swipeConversationIntent by lazy { itemTouchCallback.swipes }
    override val changelogMoreIntent by lazy { changelogDialog.moreClicks }
    override val undoArchiveIntent: Subject<Unit> = PublishSubject.create()
    override val snackbarButtonIntent: Subject<Unit> = PublishSubject.create()

    private val viewModel by lazy {
        ViewModelProvider(this, viewModelFactory)[MainViewModel::class.java]
    }
    private val toggle by lazy {
        ActionBarDrawerToggle(
            this,
            binding.drawerLayout,
            binding.toolbar,
            R.string.main_drawer_open_cd,
            0
        )
    }
    private val itemTouchHelper by lazy { ItemTouchHelper(itemTouchCallback) }
    private val progressAnimator by lazy {
        ObjectAnimator.ofInt(syncingBinding.syncingProgress, "progress", 0, 0)
    }
    private val changelogDialog by lazy { ChangelogDialog(this) }
    private val backPressedSubject: Subject<NavItem> = PublishSubject.create()

    override fun onCreate(savedInstanceState: Bundle?) {
        AndroidInjection.inject(this)
        super.onCreate(savedInstanceState)
        binding = MainActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.textoNavigation.onTabSelected = { tab ->
            when (tab) {
                0 -> binding.drawer.inbox.performClick()
                else -> dev.texto.privacy.BottomNavigation.open(this, tab)
            }
        }
        binding.drawer.archived.visibility = View.GONE
        val drawerRows = listOf(binding.drawer.inbox, binding.drawer.backup, binding.drawer.scheduled, binding.drawer.blocking, binding.drawer.messageUtils, binding.drawer.settings, binding.drawer.privacy, binding.drawer.about, binding.drawer.invite)
        val controlTint = ColorStateList.valueOf(dev.texto.privacy.TextoAppearance.controlColor(this))
        drawerRows.forEach { row ->
            dev.texto.privacy.TextoAppearance.styleSettingsCard(row)
            row.layoutParams = row.layoutParams.apply { height = (64*resources.displayMetrics.density).toInt() }
            for(i in 0 until row.childCount) (row.getChildAt(i) as? android.widget.ImageView)?.imageTintList = controlTint
        }
        dev.texto.privacy.TextoAppearance.styleSettingsCard(binding.drawer.rateLayout)
        binding.drawer.privacy.setOnClickListener {
            binding.drawerLayout.closeDrawers()
            startActivity(Intent(this@MainActivity,dev.texto.privacy.ProtectionActivity::class.java))
        }
        dev.texto.privacy.InboxArtwork.apply(this, binding.textoReachable, binding.textoHeader, binding.textoTitle, binding.textoSubtitle)
        binding.textoTitle.setOnLongClickListener { binding.drawer.archived.performClick(); true }
        binding.floatingArchive.setOnClickListener { binding.drawer.archived.performClick() }
        binding.floatingArchive.setOnLongClickListener {
            dev.texto.privacy.TextoDialogs.builder(this)
                .setTitle("Hide floating Archive button?")
                .setMessage("You can re-enable it anytime in Settings → Inbox & Groups or Themes → Navigation & groups. Long-pressing the Texto title also opens Archive.")
                .setNegativeButton("Keep", null)
                .setPositiveButton("Hide") { _, _ ->
                    dev.texto.privacy.TextoAppearance.prefs(this).edit()
                        .putBoolean("show_floating_archive", false)
                        .apply()
                    binding.floatingArchive.isVisible = false
                }
                .show()
            true
        }
        binding.textoReachable.onPrivatePull = { dev.texto.privacy.PrivacyGate.pullDown(this) }
        binding.textoGroupTabs.onGroupSelected = { groupId ->
            conversationsAdapter.clearSelection()
            if (binding.textoGroupTabs.section == dev.texto.privacy.SmsGroupStore.GroupSection.ARCHIVED) {
                lastArchivedGroupId = groupId
                val currentArchived = lastArchivedData
                if (currentArchived != null) {
                    conversationsAdapter.setConversationsSource(currentArchived, groupId)
                }
                binding.empty.text = if (groupId == dev.texto.privacy.SmsClassifier.GROUP_ALL) {
                    getString(R.string.archived_empty_text)
                } else {
                    "No archived conversations in ${dev.texto.privacy.SmsGroups.groupName(this, groupId)}"
                }
            } else {
                lastInboxGroupId = groupId
                val currentInbox = lastInboxData
                if (currentInbox != null) {
                    conversationsAdapter.setConversationsSource(currentInbox, groupId)
                }
                binding.empty.text = if (groupId == dev.texto.privacy.SmsClassifier.GROUP_ALL) {
                    getString(R.string.inbox_empty_text)
                } else {
                    "No conversations in ${dev.texto.privacy.SmsGroups.groupName(this, groupId)}"
                }
            }
        }
        binding.textoGroupTabs.onGroupsChanged = {
            conversationsAdapter.refreshGroupFilter()
            binding.textoGroupTabs.render(lastGroupCounts, lastUnreadGroups, force = true)
        }
        binding.textoGroupTabs.onMarkGroupRead = { groupId ->
            val unreadIds = conversationsAdapter.unreadThreadIdsInGroup(groupId)
            if (unreadIds.isNotEmpty()) {
                io.reactivex.Completable.fromAction {
                    messageRepo.markRead(unreadIds)
                }
                    .subscribeOn(io.reactivex.schedulers.Schedulers.io())
                    .subscribe({}, {})
            }
        }
        conversationsAdapter.selectionChanges
            .autoDisposable(scope())
            .subscribe { ids -> lastSelectedThreadIds = ids.toList() }
        conversationsAdapter.onGroupsSnapshotChanged = { counts, unread ->
            lastGroupCounts = counts
            lastUnreadGroups = unread
            binding.textoGroupTabs.render(counts, unread)
        }
        viewModel.bindView(this)
        onNewIntentIntent.onNext(intent)

        snackbarBinding = MainPermissionHintBinding.bind(binding.snackbar.inflate()).also {
            it.snackbarButton.clicks()
                .autoDisposable(scope(Lifecycle.Event.ON_DESTROY))
                .subscribe(snackbarButtonIntent)
        }

        syncingBinding = MainSyncingBinding.bind(binding.syncing.inflate()).also {
            val initialThemeColor = colors.theme().theme
            it.syncingProgress.progressTintList = ColorStateList.valueOf(initialThemeColor)
            it.syncingProgress.indeterminateTintList = ColorStateList.valueOf(initialThemeColor)
        }

        toggle.syncState()
        binding.toolbar.setNavigationOnClickListener {
            dismissKeyboard()
            homeIntent.onNext(Unit)
        }

        itemTouchCallback.adapter = conversationsAdapter
        conversationsAdapter.autoScrollToStart(binding.recyclerView)

        // Don't allow clicks to pass through the drawer layout
        binding.drawer.root.clicks().autoDisposable(scope()).subscribe()

        // Set the theme color tint to the recyclerView, progressbar, and FAB
        theme
                .autoDisposable(scope())
                .subscribe { theme ->
                    // Set the color for the drawer icons
                    val controlColor = dev.texto.privacy.TextoAppearance.controlColor(this)
                    ColorStateList.valueOf(controlColor)
                        .let { tintList ->
                            binding.drawer.inboxIcon.imageTintList = tintList
                            binding.drawer.archivedIcon.imageTintList = tintList
                        }

                    // Miscellaneous views
                    listOf(binding.drawer.plusBadge1, binding.drawer.plusBadge2).forEach { badge ->
                        badge.setBackgroundTint(theme.theme)
                        badge.setTextColor(theme.textPrimary)
                    }
                    syncingBinding.syncingProgress.progressTintList = ColorStateList.valueOf(theme.theme)
                    syncingBinding.syncingProgress.indeterminateTintList = ColorStateList.valueOf(theme.theme)
                    binding.drawer.plusIcon.setTint(theme.theme)
                    binding.drawer.rateIcon.setTint(theme.theme)
                    binding.compose.setBackgroundTint(theme.theme)

                    // Set the FAB compose icon color
                    binding.compose.setTint(theme.textPrimary)
                    binding.floatingArchive.setBackgroundTint(
                        androidx.core.graphics.ColorUtils.blendARGB(
                            resolveThemeColor(android.R.attr.windowBackground),
                            theme.theme,
                            0.22f
                        )
                    )
                    binding.floatingArchive.setTint(dev.texto.privacy.TextoAppearance.controlColor(this))
                }
    }

    override fun onResume() {
        super.onResume()
        activityResumedIntent.onNext(true)
        if (::binding.isInitialized) {
            if (dev.texto.privacy.PrivacyGate.consumeReturnToInbox()) {
                conversationsAdapter.clearSelection()
                binding.toolbarSearch.text?.clear()
                binding.drawerLayout.closeDrawers()
                binding.textoGroupTabs.selectGroup(dev.texto.privacy.SmsClassifier.GROUP_ALL, notify = false)
                backPressedSubject.onNext(NavItem.INBOX)
            }
            dev.texto.privacy.InboxArtwork.apply(this, binding.textoReachable, binding.textoHeader, binding.textoTitle, binding.textoSubtitle)
            dev.texto.privacy.TextoAppearance.smooth(binding.recyclerView)
            dev.texto.privacy.TextoAppearance.refreshRate(this)
            conversationsAdapter.refreshGroupFilter()
            binding.textoGroupTabs.render(lastGroupCounts, lastUnreadGroups, force = true)
            binding.textoNavigation.rebuild()
            binding.textoNavigation.isVisible = !searchVisible && dev.texto.privacy.BottomNavigation.enabled(this)
            dev.texto.privacy.GitHubUpdater.checkIfDue(this)
        }
    }

    override fun onStop() {
        if (!isChangingConfigurations && !dev.texto.privacy.PrivacyGate.launchingExternalPicker && ::binding.isInitialized) {
            if (binding.drawer.archived.isActivated) {
                conversationsAdapter.clearSelection()
                binding.toolbarSearch.text?.clear()
                binding.drawerLayout.closeDrawers()
                backPressedSubject.onNext(NavItem.INBOX)
            }
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent?) =
        intent?.let {
            super.onNewIntent(intent)
            it.run(onNewIntentIntent::onNext)
        } ?: Unit

    private var searchVisible = false
    private var lastInboxData: io.realm.RealmResults<dev.octoshrimpy.quik.model.Conversation>? = null
    private var lastArchivedData: io.realm.RealmResults<dev.octoshrimpy.quik.model.Conversation>? = null
    private var lastInboxGroupId: String = dev.texto.privacy.SmsClassifier.GROUP_ALL
    private var lastArchivedGroupId: String = dev.texto.privacy.SmsClassifier.GROUP_ALL
    private var lastGroupCounts: Map<String, Int> = emptyMap()
    private var lastUnreadGroups: Set<String> = emptySet()
    private var lastSelectedThreadIds: List<Long> = emptyList()

    override fun render(state: MainState) {
        if (state.hasError) {
            finish()
            return
        }

        binding.textoHeader.isVisible = state.page !is Searching && resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE
        binding.textoGroupTabs.isVisible = (state.page is Inbox || state.page is Archived) && dev.texto.privacy.SmsGroups.tabsVisible(this)
        searchVisible = state.page is Searching
        binding.textoNavigation.isVisible = !searchVisible && dev.texto.privacy.BottomNavigation.enabled(this)
        binding.textoNavigation.select(0)
        binding.textoReachable.privatePullEnabled = state.page is Inbox
        conversationsAdapter.hasScheduledConversation = state.scheduledConversationIds

        val addContact = when (state.page) {
            is Inbox -> state.page.addContact
            is Archived -> state.page.addContact
            else -> false
        }

        val markPinned = when (state.page) {
            is Inbox -> state.page.markPinned
            is Archived -> state.page.markPinned
            else -> true
        }

        val markRead = when (state.page) {
            is Inbox -> state.page.markRead
            is Archived -> state.page.markRead
            else -> true
        }

        val selectedConversations = when (state.page) {
            is Inbox -> state.page.selected
            is Archived -> state.page.selected
            else -> 0
        }

        binding.toolbarSearch.setVisible(state.page is Inbox &&
                state.page.selected == 0 ||
                state.page is Searching
        )
        binding.toolbarTitle.setVisible(binding.toolbarSearch.visibility != View.VISIBLE)

        binding.toolbar.menu.apply {
            findItem(R.id.select_all)?.isVisible =
                (conversationsAdapter.itemCount > 1) && selectedConversations != 0
            findItem(R.id.move_to_group)?.isVisible =
                (state.page is Inbox || state.page is Archived) && selectedConversations != 0
            findItem(R.id.archive)?.isVisible =
                state.page is Inbox && selectedConversations != 0
            findItem(R.id.unarchive)?.isVisible =
                state.page is Archived && selectedConversations != 0
            findItem(R.id.delete)?.isVisible = selectedConversations != 0
            findItem(R.id.add)?.isVisible = addContact && selectedConversations != 0
            findItem(R.id.pin)?.isVisible = markPinned && selectedConversations != 0
            findItem(R.id.unpin)?.isVisible = !markPinned && selectedConversations != 0
            findItem(R.id.read)?.isVisible = ( markRead && selectedConversations != 0 ) ||
                    selectedConversations > 1
            findItem(R.id.unread)?.isVisible = ( !markRead && selectedConversations != 0 ) ||
                    selectedConversations > 1
            findItem(R.id.block)?.isVisible = selectedConversations != 0
            findItem(R.id.rename)?.isVisible = selectedConversations == 1
            findItem(R.id.texto_settings_menu)?.apply {
                isVisible = selectedConversations == 0
                icon?.setTint(resolveThemeColor(android.R.attr.textColorPrimary))
            }
        }

        listOf(binding.drawer.plusBadge1, binding.drawer.plusBadge2).forEach { badge ->
            badge.isVisible = drawerBadgesExperiment.variant && !state.upgraded
        }
//        plus.isVisible = state.upgraded
        binding.drawer.plusBanner.isVisible = !state.upgraded
        binding.drawer.rateLayout.setVisible(state.showRating)

        binding.compose.setVisible(state.page is Inbox || state.page is Archived)
        binding.floatingArchive.isVisible = state.page is Inbox &&
            dev.texto.privacy.TextoAppearance.prefs(this).getBoolean("show_floating_archive", true)
        conversationsAdapter.emptyView = binding.empty.takeIf {
            state.page is Inbox || state.page is Archived
        }
        searchAdapter.emptyView = binding.empty.takeIf { state.page is Searching }

        when (state.page) {
            is Inbox -> {
                showBackButton(state.page.selected > 0)
                title = getString(R.string.main_title_selected, state.page.selected)
                if (binding.recyclerView.adapter !== conversationsAdapter)
                    binding.recyclerView.adapter = conversationsAdapter
                lastInboxData = state.page.data
                if (binding.textoGroupTabs.section != dev.texto.privacy.SmsGroupStore.GroupSection.MAIN) {
                    binding.textoGroupTabs.section = dev.texto.privacy.SmsGroupStore.GroupSection.MAIN
                    binding.textoGroupTabs.selectGroup(lastInboxGroupId, notify = false)
                }
                val visibleTabs = dev.texto.privacy.SmsGroups.tabsForSection(
                    this,
                    dev.texto.privacy.SmsGroupStore.GroupSection.MAIN,
                    lastGroupCounts
                )
                val selectedGroup = if (dev.texto.privacy.SmsGroups.tabsVisible(this)) {
                    val cur = binding.textoGroupTabs.currentGroupId()
                    if (visibleTabs.any { it.id == cur }) cur
                    else {
                        val fallback = visibleTabs.firstOrNull()?.id ?: dev.texto.privacy.SmsClassifier.GROUP_ALL
                        binding.textoGroupTabs.selectGroup(fallback, notify = false)
                        fallback
                    }
                } else {
                    dev.texto.privacy.SmsClassifier.GROUP_ALL
                }
                lastInboxGroupId = selectedGroup
                conversationsAdapter.setConversationsSource(state.page.data, selectedGroup)
                binding.textoGroupTabs.render(lastGroupCounts, lastUnreadGroups)
                itemTouchHelper.attachToRecyclerView(binding.recyclerView)
                binding.empty.text = if (selectedGroup == dev.texto.privacy.SmsClassifier.GROUP_ALL) {
                    getString(R.string.inbox_empty_text)
                } else {
                    "No conversations in ${dev.texto.privacy.SmsGroups.groupName(this, selectedGroup)}"
                }
            }

            is Searching -> {
                showBackButton(true)
                if (binding.recyclerView.adapter !== searchAdapter) binding.recyclerView.adapter = searchAdapter
                searchAdapter.data = state.page.data ?: listOf()
                itemTouchHelper.attachToRecyclerView(null)
                binding.empty.setText(R.string.inbox_search_empty_text)
            }

            is Archived -> {
                showBackButton(state.page.selected > 0)
                title = when (state.page.selected != 0) {
                    true -> getString(R.string.main_title_selected, state.page.selected)
                    false -> getString(R.string.title_archived)
                }
                if (binding.recyclerView.adapter !== conversationsAdapter)
                    binding.recyclerView.adapter = conversationsAdapter
                lastArchivedData = state.page.data
                if (binding.textoGroupTabs.section != dev.texto.privacy.SmsGroupStore.GroupSection.ARCHIVED) {
                    binding.textoGroupTabs.section = dev.texto.privacy.SmsGroupStore.GroupSection.ARCHIVED
                    binding.textoGroupTabs.selectGroup(lastArchivedGroupId, notify = false)
                }
                val visibleTabs = dev.texto.privacy.SmsGroups.tabsForSection(
                    this,
                    dev.texto.privacy.SmsGroupStore.GroupSection.ARCHIVED,
                    lastGroupCounts
                )
                val selectedGroup = if (dev.texto.privacy.SmsGroups.tabsVisible(this)) {
                    val cur = binding.textoGroupTabs.currentGroupId()
                    if (visibleTabs.any { it.id == cur }) cur
                    else {
                        val fallback = visibleTabs.firstOrNull()?.id ?: dev.texto.privacy.SmsClassifier.GROUP_ALL
                        binding.textoGroupTabs.selectGroup(fallback, notify = false)
                        fallback
                    }
                } else {
                    dev.texto.privacy.SmsClassifier.GROUP_ALL
                }
                lastArchivedGroupId = selectedGroup
                conversationsAdapter.setConversationsSource(
                    state.page.data,
                    selectedGroup,
                    reportCounts = true
                )
                binding.textoGroupTabs.render(lastGroupCounts, lastUnreadGroups)
                itemTouchHelper.attachToRecyclerView(null)
                binding.empty.text = if (selectedGroup == dev.texto.privacy.SmsClassifier.GROUP_ALL) {
                    getString(R.string.archived_empty_text)
                } else {
                    "No archived conversations in ${dev.texto.privacy.SmsGroups.groupName(this, selectedGroup)}"
                }
            }

            else -> {}
        }

        binding.drawer.inbox.isActivated = state.page is Inbox
        binding.drawer.archived.isActivated = state.page is Archived

        if (binding.drawerLayout.isDrawerOpen(GravityCompat.START) && !state.drawerOpen)
            binding.drawerLayout.closeDrawer(GravityCompat.START)
        else if (!binding.drawerLayout.isDrawerVisible(GravityCompat.START) && state.drawerOpen)
            binding.drawerLayout.openDrawer(GravityCompat.START)

        when (state.syncing) {
            is SyncRepository.SyncProgress.Idle -> {
                syncingBinding.root.isVisible = false
                snackbarBinding.root.isVisible = (!state.defaultSms ||
                        !state.smsPermission ||
                        !state.contactPermission ||
                        !state.notificationPermission)
            }

            is SyncRepository.SyncProgress.Running -> {
                syncingBinding.root.isVisible = true
                syncingBinding.syncingProgress.max = state.syncing.max
                progressAnimator.apply {
                    setIntValues(syncingBinding.syncingProgress.progress, state.syncing.progress)
                }.start()
                syncingBinding.syncingProgress.isIndeterminate = state.syncing.indeterminate
                snackbarBinding.root.isVisible = false
            }

            is SyncRepository.SyncProgress.ParsingEmojis -> {
                syncingBinding.root.isVisible = true
                syncingBinding.syncingLabel.setText(getString(R.string.main_sync_emojis))
                syncingBinding.syncingProgress.max = state.syncing.max
                progressAnimator.apply {
                    setIntValues(syncingBinding.syncingProgress.progress, state.syncing.progress)
                }.start()
                syncingBinding.syncingProgress.isIndeterminate = state.syncing.indeterminate
                snackbarBinding.root.isVisible = false
            }
        }

        when {
            !state.defaultSms -> {
                snackbarBinding.snackbarTitle.setText(R.string.main_default_sms_title)
                snackbarBinding.snackbarMessage.setText(R.string.main_default_sms_message)
                snackbarBinding.snackbarButton.setText(R.string.main_default_sms_change)
            }

            !state.smsPermission -> {
                snackbarBinding.snackbarTitle.setText(R.string.main_permission_required)
                snackbarBinding.snackbarMessage.setText(R.string.main_permission_sms)
                snackbarBinding.snackbarButton.setText(R.string.main_permission_allow)
            }

            !state.contactPermission -> {
                snackbarBinding.snackbarTitle.setText(R.string.main_permission_required)
                snackbarBinding.snackbarMessage.setText(R.string.main_permission_contacts)
                snackbarBinding.snackbarButton.setText(R.string.main_permission_allow)
            }

            !state.notificationPermission -> {
                snackbarBinding.snackbarTitle.setText(R.string.main_permission_required)
                snackbarBinding.snackbarMessage.setText(R.string.main_permission_notifications)
                snackbarBinding.snackbarButton.setText(R.string.main_permission_allow)
            }
        }
    }



    override fun onPause() {
        // Search contains detached message previews. Discard them before another
        // screen can change a number's privacy rules; never show a stale preview.
        if (searchVisible) {
            searchAdapter.data = emptyList()
            binding.toolbarSearch.text = null
        }
        super.onPause()
        activityResumedIntent.onNext(false)
    }

    override fun onDestroy() {
        changelogDialog.dismiss()
        disposables.dispose()
        super.onDestroy()
    }

    override fun showBackButton(show: Boolean) =
        toggle.let {
            it.onDrawerSlide(binding.drawer.root, if (show) 1f else 0f)
            it.drawerArrowDrawable.color = when (show) {
                true -> resolveThemeColor(android.R.attr.textColorSecondary)
                false -> resolveThemeColor(android.R.attr.textColorPrimary)
            }
        }

    override fun requestDefaultSms() =
        externalNavigator.showDefaultSmsDialog(this)

    override fun requestPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CONTACTS
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            permissions += Manifest.permission.POST_NOTIFICATIONS

        ActivityCompat.requestPermissions(this, permissions.toTypedArray(), 0)
    }

    override fun clearSearch() {
        dismissKeyboard()
        binding.toolbarSearch.text = null
    }

    override fun clearSelection() = conversationsAdapter.clearSelection()

    override fun toggleSelectAll() = conversationsAdapter.toggleSelectAll()

    override fun themeChanged() = binding.recyclerView.scrapViews()

    override fun showBlockingDialog(conversations: List<Long>, block: Boolean) {
        blockingDialog.show(this, conversations, block)
    }

    override fun showDeleteDialog(conversations: List<Long>) {
        dev.texto.privacy.TextoDialogs.builder(this)
            .setTitle(R.string.dialog_delete_title)
            .setMessage(
                resources.getQuantityString(
                    R.plurals.dialog_delete_message,
                    conversations.size,
                    conversations.size
                )
            )
            .setPositiveButton(R.string.button_delete) { _, _ -> confirmDeleteIntent.onNext(conversations) }
            .setNegativeButton(R.string.button_cancel, null)
            .show()
    }

    override fun showRenameDialog(conversationName: String) =
        TextInputDialog(
            this,
            getString(R.string.info_name),
            renameConversationIntent::onNext
        )
            .setText(conversationName)
            .show()

    override fun showChangelog(changelog: ChangelogManager.CumulativeChangelog) =
        changelogDialog.show(changelog)

    override fun showArchivedSnackbar(countConversationsArchived: Int, isArchiving: Boolean) =
        Snackbar.make(
            binding.drawerLayout,
            if (isArchiving) {
                resources.getQuantityString(R.plurals.toast_archived, countConversationsArchived, countConversationsArchived)
            } else {
                resources.getQuantityString(R.plurals.toast_unarchived, countConversationsArchived, countConversationsArchived)
            },
            if (countConversationsArchived < 10) Snackbar.LENGTH_LONG
            else Snackbar.LENGTH_INDEFINITE
        ).let {
            it.setAction(R.string.button_undo) { undoArchiveIntent.onNext(Unit) }
            it.setActionTextColor(colors.theme().theme)
            it.show()
        }

    override fun lockConversation(threadId: Long) {
        dev.texto.privacy.ThreadActions.lockConversation(this, threadId)
    }

    override fun onCreateOptionsMenu(menu: Menu?) =
        menu?.let {
            menuInflater.inflate(R.menu.main, it)
            it.findItem(R.id.texto_settings_menu)?.icon?.setTint(resolveThemeColor(android.R.attr.textColorPrimary))
            super.onCreateOptionsMenu(it)
        } ?: false

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.texto_settings_menu -> {
                val anchor = binding.toolbar.findViewById<View>(R.id.texto_settings_menu) ?: binding.toolbar
                dev.texto.privacy.TextoOverflowMenu.show(this, anchor)
            }
            R.id.move_to_group -> {
                val ids = lastSelectedThreadIds.toList()
                if (ids.isNotEmpty()) {
                    dev.texto.privacy.ThreadActions.showBatchMoveToGroupDialog(this, ids) {
                        conversationsAdapter.clearSelection()
                        conversationsAdapter.refreshGroupFilter()
                        binding.textoGroupTabs.render(lastGroupCounts, lastUnreadGroups, force = true)
                    }
                }
            }
            else -> optionsItemIntent.onNext(item.itemId)
        }
        return true
    }

    override fun onBackPressed() = backPressedSubject.onNext(NavItem.BACK)

    override fun drawerToggled(opened: Boolean) {
        if (opened) {
            dismissKeyboard()
            if (!binding.drawer.inbox.isInTouchMode)
                binding.drawer.inbox.requestFocus()
        } else
            binding.toolbarSearch.requestFocus()
    }
}
