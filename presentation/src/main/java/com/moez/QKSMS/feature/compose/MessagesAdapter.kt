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
package dev.octoshrimpy.quik.feature.compose

import android.animation.ObjectAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.method.ArrowKeyMovementMethod
import android.text.style.ClickableSpan
import android.text.style.StyleSpan
import android.text.style.URLSpan
import android.text.util.Linkify
import android.util.LruCache
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import androidx.core.text.PrecomputedTextCompat
import androidx.core.widget.TextViewCompat
import com.jakewharton.rxbinding2.view.clicks
import com.moez.QKSMS.common.QkMediaPlayer
import dev.octoshrimpy.quik.R
import dev.octoshrimpy.quik.common.base.QkRealmAdapter
import dev.octoshrimpy.quik.common.base.QkViewHolder
import dev.octoshrimpy.quik.common.util.ClipboardUtils
import dev.octoshrimpy.quik.common.util.Colors
import dev.octoshrimpy.quik.common.util.DateFormatter
import dev.octoshrimpy.quik.common.util.TextViewStyler
import dev.octoshrimpy.quik.common.util.extensions.dpToPx
import dev.octoshrimpy.quik.common.util.extensions.setPadding
import dev.octoshrimpy.quik.common.util.extensions.setTint
import dev.octoshrimpy.quik.common.util.extensions.setVisible
import dev.octoshrimpy.quik.compat.SubscriptionManagerCompat
import dev.octoshrimpy.quik.extensions.isSmil
import dev.octoshrimpy.quik.extensions.isText
import dev.octoshrimpy.quik.extensions.joinTo
import dev.octoshrimpy.quik.extensions.millisecondsToMinutes
import dev.octoshrimpy.quik.extensions.truncateWithEllipses
import dev.octoshrimpy.quik.feature.compose.BubbleUtils.canGroup
import dev.octoshrimpy.quik.feature.compose.BubbleUtils.getBubble
import dev.octoshrimpy.quik.feature.compose.part.PartsAdapter
import dev.octoshrimpy.quik.feature.extensions.isEmojiOnly
import dev.octoshrimpy.quik.model.Conversation
import dev.octoshrimpy.quik.model.Message
import dev.octoshrimpy.quik.model.Recipient
import dev.octoshrimpy.quik.databinding.MessageListItemInBinding
import dev.octoshrimpy.quik.databinding.MessageListItemOutBinding
import dev.octoshrimpy.quik.util.PhoneNumberUtils
import dev.octoshrimpy.quik.util.Preferences
import io.reactivex.android.schedulers.AndroidSchedulers
import io.reactivex.disposables.CompositeDisposable
import io.reactivex.disposables.Disposable
import io.reactivex.schedulers.Schedulers
import io.reactivex.subjects.PublishSubject
import io.reactivex.subjects.Subject
import io.realm.RealmResults
import java.util.*
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Provider

class MessagesAdapter @Inject constructor(
    subscriptionManager: SubscriptionManagerCompat,
    private val context: Context,
    private val colors: Colors,
    private val dateFormatter: DateFormatter,
    private val partsAdapterProvider: Provider<PartsAdapter>,
    private val phoneNumberUtils: PhoneNumberUtils,
    private val prefs: Preferences,
    private val textViewStyler: TextViewStyler,
) : QkRealmAdapter<Message, QkViewHolder>() {
    class AudioState(
        var partId: Long = -1,
        var state: QkMediaPlayer.PlayingState = QkMediaPlayer.PlayingState.Stopped,
        var seekBarUpdater: Disposable? = null,
        var viewHolder: QkViewHolder? = null
    )

    companion object {
        private const val VIEW_TYPE_MESSAGE_IN = 0
        private const val VIEW_TYPE_MESSAGE_OUT = 1

        private const val MAX_MESSAGE_DISPLAY_LENGTH = 5000
    }

    // click events passed back to compose view model
    val partClicks: Subject<Long> = PublishSubject.create()
    val messageLinkClicks: Subject<Uri> = PublishSubject.create()
    val cancelSendingClicks: Subject<Long> = PublishSubject.create()
    val sendNowClicks: Subject<Long> = PublishSubject.create()
    val resendClicks: Subject<Long> = PublishSubject.create()
    val partContextMenuRegistrar: Subject<View> = PublishSubject.create()
    val reactionClicks: Subject<Long> = PublishSubject.create()

    var data: Pair<Conversation, RealmResults<Message>>? = null
        set(value) {
            if (field === value) return

            val previousThreadId = field?.first?.takeIf { it.isValid }?.id
            val nextThreadId = value?.first?.takeIf { it.isValid }?.id
            detachPrewarmListener()
            field = value
            contactCache.clear()
            if (previousThreadId != nextThreadId) {
                prewarmDisposables.clear()
                synchronized(bodyCache) { bodyCache.evictAll() }
            }

            updateData(value?.second)
            value?.second?.let(::attachAndPrewarm)
        }

    /**
     * Safely return the conversation, if available
     */
    private val conversation: Conversation?
        get() = data?.first?.takeIf { it.isValid }

    private val contactCache = ContactCache()
    private val expanded = HashMap<Long, Boolean>()
    private data class CachedMessageBody(
        val textHash: Int,
        val textLength: Int,
        val linkMode: Int,
        val subject: String,
        val emojiOnly: Boolean,
        val otpCode: String?,
        val spans: CharSequence
    )
    private data class PrewarmItem(
        val id: Long,
        val rawBody: String,
        val subject: String,
        val isIncoming: Boolean
    )
    private val bodyCache = LruCache<Long, CachedMessageBody>(256)
    private val prewarmDisposables = CompositeDisposable()
    private var prewarmResults: RealmResults<Message>? = null
    private val prewarmListener = io.realm.RealmChangeListener<RealmResults<Message>> { loaded ->
        if (loaded.isLoaded && loaded.isValid && loaded.isNotEmpty()) {
            prewarmLatestWindow(loaded)
        }
    }
    @Volatile private var primaryTextMetrics: PrecomputedTextCompat.Params? = null
    private val subs = subscriptionManager.activeSubscriptionInfoList

    var theme: Colors.Theme = colors.theme()

    private val audioState = AudioState()

    private fun attachAndPrewarm(results: RealmResults<Message>) {
        prewarmResults = results
        if (results.isValid) {
            results.addChangeListener(prewarmListener)
        }
        if (results.isLoaded && results.isValid && results.isNotEmpty()) {
            prewarmLatestWindow(results)
        }
    }

    private fun detachPrewarmListener() {
        prewarmResults?.takeIf { it.isValid }?.removeChangeListener(prewarmListener)
        prewarmResults = null
    }

    private fun prewarmLatestWindow(results: RealmResults<Message>) {
        if (!results.isLoaded || !results.isValid || results.isEmpty()) return
        val total = results.size
        val start = (total - 48).coerceAtLeast(0)
        val linkMode = prefs.messageLinkHandling.get()
        val items = ArrayList<PrewarmItem>(total - start)
        for (i in start until total) {
            val msg = results[i] ?: continue
            if (synchronized(bodyCache) { bodyCache.get(msg.id)?.linkMode == linkMode }) continue
            items.add(
                PrewarmItem(
                    id = msg.id,
                    rawBody = msg.getText(false),
                    subject = msg.getCleansedSubject(),
                    isIncoming = !msg.isMe()
                )
            )
        }
        if (items.isEmpty()) return
        val metrics = primaryTextMetrics
        prewarmDisposables.add(
            io.reactivex.Single.fromCallable {
                for (item in items) {
                    val display = buildDisplayCharSequence(item.subject, item.rawBody).first
                    val entry = getOrBuildCachedBody(
                        messageId = item.id,
                        displayText = display,
                        subject = item.subject,
                        linkMode = linkMode,
                        isIncoming = item.isIncoming
                    )
                    if (metrics != null && !entry.emojiOnly && entry.textLength > 40) {
                        runCatching { PrecomputedTextCompat.create(entry.spans, metrics) }
                    }
                }
            }
                .subscribeOn(Schedulers.computation())
                .subscribe({}, {})
        )
    }

    private fun buildDisplayCharSequence(subject: String, bodyText: String): Pair<CharSequence, Boolean> {
        val joined = subject.joinTo(bodyText, "\n")
        val truncated = joined.length > MAX_MESSAGE_DISPLAY_LENGTH
        val seq: CharSequence = if (subject.isNotBlank()) {
            SpannableString(joined.truncateWithEllipses(MAX_MESSAGE_DISPLAY_LENGTH)).apply {
                setSpan(
                    StyleSpan(Typeface.BOLD),
                    0,
                    subject.length.coerceAtMost(length),
                    Spannable.SPAN_INCLUSIVE_EXCLUSIVE
                )
            }
        } else {
            joined.truncateWithEllipses(MAX_MESSAGE_DISPLAY_LENGTH)
        }
        return Pair(seq, truncated)
    }

    private fun getCachedBody(
        messageId: Long,
        displayText: CharSequence,
        subject: String,
        linkMode: Int
    ): CachedMessageBody? {
        val str = displayText.toString()
        val hash = str.hashCode()
        val len = str.length
        val cached = synchronized(bodyCache) { bodyCache.get(messageId) } ?: return null
        return if (cached.textHash == hash &&
            cached.textLength == len &&
            cached.linkMode == linkMode &&
            cached.subject == subject
        ) cached else null
    }

    private fun getOrBuildCachedBody(
        messageId: Long,
        displayText: CharSequence,
        subject: String,
        linkMode: Int,
        isIncoming: Boolean
    ): CachedMessageBody {
        getCachedBody(messageId, displayText, subject, linkMode)?.let { return it }

        val plainString = displayText.toString()
        val emojiOnly = displayText.isEmojiOnly()
        val otpCode = if (isIncoming && !emojiOnly) {
            dev.texto.privacy.OtpDetector.extract(plainString)
        } else {
            null
        }

        val linked = SpannableStringBuilder(displayText)
        val mask = Linkify.PHONE_NUMBERS or
            if (linkMode == Preferences.MESSAGE_LINK_HANDLING_BLOCK) 0
            else (Linkify.EMAIL_ADDRESSES or Linkify.WEB_URLS)
        Linkify.addLinks(linked, mask)
        for (span in linked.getSpans(0, linked.length, URLSpan::class.java)) {
            val start = linked.getSpanStart(span)
            val end = linked.getSpanEnd(span)
            val phone = span.url.startsWith("tel:", ignoreCase = true)
            if (phone || linkMode == Preferences.MESSAGE_LINK_HANDLING_ASK) {
                val visibleNumber = linked.subSequence(start, end).toString()
                linked.setSpan(object : ClickableSpan() {
                    override fun onClick(widget: View) {
                        if (phone) dev.texto.privacy.PhoneDialing.choose(widget.context, visibleNumber)
                        else messageLinkClicks.onNext(span.url.toUri())
                    }
                }, start, end, linked.getSpanFlags(span))
                linked.removeSpan(span)
            }
        }

        val built = CachedMessageBody(
            textHash = plainString.hashCode(),
            textLength = plainString.length,
            linkMode = linkMode,
            subject = subject,
            emojiOnly = emojiOnly,
            otpCode = otpCode,
            spans = linked
        )
        synchronized(bodyCache) {
            bodyCache.put(messageId, built)
        }
        return built
    }

    override fun onDetachedFromRecyclerView(recyclerView: androidx.recyclerview.widget.RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        detachPrewarmListener()
        prewarmDisposables.clear()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): QkViewHolder {
        // Use the parent's context to inflate the layout, otherwise link clicks will crash the app
        val inflater = LayoutInflater.from(parent.context)

        val view: View
        val body: TextView
        val parts: View
        val status: View

        if (viewType == VIEW_TYPE_MESSAGE_OUT) {
            val binding = MessageListItemOutBinding.inflate(inflater, parent, false)
            view = binding.root
            body = binding.body
            parts = binding.parts
            status = binding.status
            binding.cancelIcon.setTint(theme.theme)
            binding.cancel.setTint(theme.theme)
            binding.sendNowIcon.setTint(theme.theme)
            binding.resendIcon.setTint(theme.theme)
        } else {
            val binding = MessageListItemInBinding.inflate(inflater, parent, false)
            view = binding.root
            body = binding.body
            parts = binding.parts
            status = binding.status
        }

        dev.texto.privacy.MessageSelectionGesture.attach(body,view) { hasSelection() }
        body.hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        body.breakStrategy = Layout.BREAK_STRATEGY_SIMPLE

        // register recycler view with compose activity for context menus
        partContextMenuRegistrar.onNext(parts)

        return QkViewHolder(view).apply {
            view.setOnClickListener {
                getItem(adapterPosition)?.let {
                    when (toggleSelection(it.id, false)) {
                        true -> view.isActivated = isSelected(it.id)
                        false -> {
                            expanded[it.id] = status.visibility != View.VISIBLE
                            notifyItemChanged(adapterPosition)
                        }
                    }
                }
            }
            view.setOnLongClickListener {
                getItem(adapterPosition)?.let {
                    toggleSelection(it.id)
                    view.isActivated = isSelected(it.id)
                }
                true
            }
        }
    }

    override fun onBindViewHolder(holder: QkViewHolder, position: Int) {
        val message = getItem(position) ?: return
        val previous = if (position == 0) null else getItem(position - 1)
        val next = if (position == itemCount - 1) null else getItem(position + 1)

        val theme = when (message.isMe()) {
            true -> colors.theme()
            false -> colors.theme(contactCache[message.address])
        }

        // Update the selected state
        holder.itemView.isActivated = isSelected(message.id) || highlight == message.id

        // Get views based on message type
        val isOutgoing = message.isMe()
        val timestamp: TextView
        val simIndex: TextView
        val sim: ImageView
        val body: TextView
        val parts: androidx.recyclerview.widget.RecyclerView
        val reactions: View
        val reactionText: TextView
        val status: TextView
        var otpChip: TextView? = null

        if (isOutgoing) {
            val binding = MessageListItemOutBinding.bind(holder.itemView)
            timestamp = binding.timestamp
            simIndex = binding.simIndex
            sim = binding.sim
            body = binding.body
            parts = binding.parts
            reactions = binding.reactions
            reactionText = binding.reactionText
            status = binding.status

            // bind the cancelFrame (cancel button) and send now button
            val isCancellable = message.isSending() && message.date > System.currentTimeMillis()

            if (isCancellable) {
                binding.cancelFrame.visibility = View.VISIBLE
                binding.sendNowIcon.visibility = View.VISIBLE

                binding.cancelFrame.setOnClickListener { cancelSendingClicks.onNext(message.id) }
                binding.sendNowIcon.setOnClickListener { sendNowClicks.onNext(message.id) }

                binding.cancel.progress = 2

                val delay = when (prefs.sendDelay.get()) {
                    Preferences.SEND_DELAY_SHORT -> 3000
                    Preferences.SEND_DELAY_MEDIUM -> 5000
                    Preferences.SEND_DELAY_LONG -> 10000
                    else -> 0
                }
                val progress =
                    (1 - (message.date - System.currentTimeMillis()) / delay.toFloat()) * 100

                ObjectAnimator.ofInt(binding.cancel, "progress", progress.toInt(), 100)
                    .setDuration(message.date - System.currentTimeMillis())
                    .start()
            } else {
                binding.cancelFrame.visibility = View.GONE
                binding.sendNowIcon.visibility = View.GONE

                binding.cancelFrame.setOnClickListener(null)
                binding.sendNowIcon.setOnClickListener(null)
            }

            // bind the resend icon view
            if (message.isFailedMessage()) {
                binding.resendIcon.visibility = View.VISIBLE
                binding.resendIcon.setOnClickListener {
                    resendClicks.onNext(message.id)
                    binding.resendIcon.visibility = View.GONE
                }
            } else {
                binding.resendIcon.visibility = View.GONE
            }

        } else {
            val binding = MessageListItemInBinding.bind(holder.itemView)
            timestamp = binding.timestamp
            simIndex = binding.simIndex
            sim = binding.sim
            body = binding.body
            parts = binding.parts
            reactions = binding.reactions
            reactionText = binding.reactionText
            status = binding.status
            otpChip = binding.otpCopyChip

            // Bind the avatar and bubble colour
            binding.avatar.apply {
                setRecipient(contactCache[message.address])
                setVisible(!canGroup(message, next), View.INVISIBLE)
            }


        }

        dev.texto.privacy.MessageSelectionGesture.bind(body,message.id)
        val subject = message.getCleansedSubject()
        val (displayText, isMsgTextTruncated) = buildDisplayCharSequence(subject, message.getText(false))

        // Bind the message status
        bindStatus(status, isMsgTextTruncated, message, next)

        // Bind the timestamp
        val subscription = subs.find { it.subscriptionId == message.subId }

        timestamp.apply {
            text = dateFormatter.getMessageTimestamp(message.date)
            setVisible(
                    ((message.date - (previous?.date ?: 0))
                        .millisecondsToMinutes() >= BubbleUtils.TIMESTAMP_THRESHOLD) ||
                            (message.subId != previous?.subId) &&
                            (subscription != null)
            )
        }

        simIndex.text = subscription?.simSlotIndex?.plus(1)?.toString()

        ((message.subId != previous?.subId) && (subscription != null) && (subs.size > 1)).also {
            sim.setVisible(it)
            simIndex.setVisible(it)
        }

        // Bind the grouping
        holder.itemView.setPadding(
            bottom = if (canGroup(message, next)) 0 else 8.dpToPx(context)
        )

        val linkMode = prefs.messageLinkHandling.get()
        val msgId = message.id
        body.setTag(R.id.texto_message_links, msgId)
        body.autoLinkMask = 0
        body.linksClickable = true
        body.movementMethod = ArrowKeyMovementMethod.getInstance()

        val cachedEntry = getCachedBody(msgId, displayText, subject, linkMode)
        val emojiOnly: Boolean

        if (cachedEntry != null || displayText.length <= 160) {
            val resolved = cachedEntry ?: getOrBuildCachedBody(
                messageId = msgId,
                displayText = displayText,
                subject = subject,
                linkMode = linkMode,
                isIncoming = !isOutgoing
            )
            emojiOnly = resolved.emojiOnly
            textViewStyler.setTextSize(
                body,
                if (emojiOnly) TextViewStyler.SIZE_EMOJI else TextViewStyler.SIZE_PRIMARY
            )
            if (!emojiOnly && primaryTextMetrics == null) {
                primaryTextMetrics = runCatching { TextViewCompat.getTextMetricsParams(body) }.getOrNull()
            }
            if (!android.text.TextUtils.equals(body.text, resolved.spans)) {
                body.text = resolved.spans
            }
            body.setVisible(message.isSms() || resolved.spans.isNotBlank())
            bindOtpCopyChip(otpChip, resolved.otpCode)
        } else {
            // Long uncached message during fast scroll: bind lightweight text immediately,
            // then linkify, warm native glyph layout cache, and extract OTP off the UI thread.
            emojiOnly = false
            textViewStyler.setTextSize(body, TextViewStyler.SIZE_PRIMARY)
            val metrics = primaryTextMetrics
                ?: runCatching { TextViewCompat.getTextMetricsParams(body) }.getOrNull()
                    .also { primaryTextMetrics = it }
            if (!android.text.TextUtils.equals(body.text, displayText)) {
                body.text = displayText
            }
            body.setVisible(true)
            bindOtpCopyChip(otpChip, null)

            prewarmDisposables.add(
                io.reactivex.Single.fromCallable {
                    val built = getOrBuildCachedBody(
                        messageId = msgId,
                        displayText = displayText,
                        subject = subject,
                        linkMode = linkMode,
                        isIncoming = !isOutgoing
                    )
                    if (metrics != null) {
                        runCatching { PrecomputedTextCompat.create(built.spans, metrics) }
                    }
                    built
                }
                    .subscribeOn(Schedulers.computation())
                    .observeOn(AndroidSchedulers.mainThread())
                    .subscribe({ built ->
                        if (body.getTag(R.id.texto_message_links) == msgId) {
                            if (!android.text.TextUtils.equals(body.text, built.spans)) {
                                body.text = built.spans
                            }
                            bindOtpCopyChip(otpChip, built.otpCode)
                        }
                    }, {})
            )
        }
        val classicBubble = if (dev.texto.privacy.TextoAppearance.prefs(context).getString("bubbles", "fluid") == "classic")
            getBubble(emojiOnly = emojiOnly,
                canGroupWithPrevious = canGroup(message, previous) || message.parts.any { !it.isSmil() && !it.isText() },
                canGroupWithNext = canGroup(message, next), isMe = message.isMe()) else null
        // Keep the shared drawable on recycled rows; grouping changes only the cached corner mask.
        dev.texto.privacy.MessageBodyStyle.apply(body, isOutgoing, theme.theme, emojiOnly, classicBubble)

        // SMS rows need no attachment adapter. MMS rows reuse their adapter and click stream.
        val hasAttachments = message.parts.any { !it.isSmil() && !it.isText() }
        parts.visibility = if (hasAttachments) View.VISIBLE else View.GONE
        if (hasAttachments) {
            dev.texto.privacy.MessageBodyStyle.selectionOverlay(parts,dev.texto.privacy.TextoAppearance.accent(context))
            parts.isActivated=holder.itemView.isActivated
            val attachmentAdapter = (parts.adapter as? PartsAdapter) ?: partsAdapterProvider.get().also {
                parts.adapter = it
                parts.itemAnimator = null
                it.clicks.subscribe(partClicks)
            }
            attachmentAdapter.theme = theme
            attachmentAdapter.setData(message, previous, next, holder, audioState)
            attachmentAdapter.contextMenuValue = message.id
            // Grouping and theme can change even when attachment IDs are unchanged.
            attachmentAdapter.notifyDataSetChanged()
        } else if (parts.adapter != null) {
            // Clear references when a recycled MMS holder displays SMS.
            (parts.adapter as? PartsAdapter)?.data = emptyList()
        }

        showEmojiReactions(reactions, reactionText, message)
    }

    private fun bindOtpCopyChip(chip: TextView?, otpCode: String?) {
        if (chip == null) return
        if (otpCode.isNullOrBlank()) {
            chip.visibility = View.GONE
            chip.setOnClickListener(null)
            return
        }

        val viewContext = chip.context
        val d = viewContext.resources.displayMetrics.density
        val accent = dev.texto.privacy.TextoAppearance.accent(viewContext)
        val control = dev.texto.privacy.TextoAppearance.controlColor(viewContext)
        val ink = dev.texto.privacy.TextoAppearance.readableText(viewContext)

        val shape = GradientDrawable().apply {
            cornerRadius = 999f
            setColor(ColorUtils.setAlphaComponent(accent, 34))
            setStroke((1f * d).toInt().coerceAtLeast(1), ColorUtils.setAlphaComponent(control, 110))
        }
        chip.background = RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 56)),
            shape,
            null
        )
        chip.setTextColor(ink)

        val iconSize = (15f * d).toInt()
        val copyIcon = ContextCompat.getDrawable(viewContext, R.drawable.ic_content_copy_black_24dp)
            ?.mutate()
            ?.apply {
                setBounds(0, 0, iconSize, iconSize)
                setTint(control)
            }
        chip.setCompoundDrawablesRelative(copyIcon, null, null, null)

        val label = "Copy $otpCode"
        if (chip.text?.toString() != label) {
            chip.text = label
        }
        chip.visibility = View.VISIBLE
        chip.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            ClipboardUtils.copy(viewContext, otpCode)
            Toast.makeText(viewContext, "Copied code $otpCode", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showEmojiReactions(reactionsContainer: View, reactionTextView: TextView, message: Message) {
        val reactions = message.emojiReactions
        val hasReactions = reactions.isNotEmpty()

        if (hasReactions) {
            val uniqueEmojis = reactions.map { it.emoji }.distinct()
            val totalCount = reactions.size

            // Show unique emojis followed by total count
            val reactionText = if (totalCount == 1) {
                uniqueEmojis.first()
            } else {
                "${uniqueEmojis.joinToString("")}\u00A0$totalCount"
            }

            reactionTextView.text = reactionText
            reactionTextView.setOnClickListener { reactionClicks.onNext(message.id) }
            reactionsContainer.setVisible(true)
        } else {
            reactionsContainer.setVisible(false)
            reactionTextView.setOnClickListener(null)
        }
    }


    private fun bindStatus(
        statusView: TextView,
        bodyTextTruncated: Boolean,
        message: Message,
        next: Message?
    ) {
        statusView.apply {
            text = when {
                message.isSending() -> context.getString(R.string.message_status_sending)
                message.isDelivered() -> "✓✓ " + context.getString(
                    R.string.message_status_delivered,
                    dateFormatter.getTimestamp(message.dateSent)
                )
                message.isFailedMessage() -> context.getString(R.string.message_status_failed)
                bodyTextTruncated -> context.getString(R.string.message_body_too_long_to_display)
                (!message.isMe() && (conversation?.recipients?.size ?: 0) > 1) ->
                    // incoming group message
                    "${contactCache[message.address]?.getDisplayName()} • ${
                        dateFormatter.getTimestamp(message.date)}"
                message.isMe() -> "✓ Sent · ${dateFormatter.getTimestamp(message.date)}"
                else -> "↓ Received · ${dateFormatter.getTimestamp(message.date)}"
            }

            val age = TimeUnit.MILLISECONDS.toMinutes(
                System.currentTimeMillis() - message.date
            )

            setVisible(
                when {
                    expanded[message.id] == true -> true
                    message.isSending() -> true
                    message.isFailedMessage() -> true
                    bodyTextTruncated -> true
                    expanded[message.id] == false -> false
                    !message.isSending() -> true
                    ((conversation?.recipients?.size ?: 0) > 1) &&
                            !message.isMe() && next?.compareSender(message) != true -> true
                    (message.isDelivered() &&
                            (next?.isDelivered() != true) &&
                            (age <= BubbleUtils.TIMESTAMP_THRESHOLD)) -> true

                    else -> false
                }
            )
        }
    }

    override fun getItemId(position: Int): Long {
        return getItem(position)?.id ?: -1
    }

    override fun getItemViewType(position: Int): Int {
        val message = getItem(position) ?: return -1
        return when (message.isMe()) {
            true -> VIEW_TYPE_MESSAGE_OUT
            false -> VIEW_TYPE_MESSAGE_IN
        }
    }

    fun expandMessages(messageIds: List<Long>, expand: Boolean) {
        messageIds.forEach { expanded[it] = expand }
        notifyDataSetChanged()
    }

    /**
     * Cache the contacts in a map by the address, because the messages we're binding don't have
     * a reference to the contact.
     */
    private inner class ContactCache : HashMap<String, Recipient?>() {
        override fun get(key: String): Recipient? {
            if (super.get(key)?.isValid != true)
                set(
                    key,
                    conversation?.recipients?.firstOrNull {
                        phoneNumberUtils.compare(it.address, key)
                    }
                )

            return super.get(key)?.takeIf { it.isValid }
        }

    }
}
