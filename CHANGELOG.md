# Changelog

## 1.8.9 — 2 January 2027

- Fixed **inbox scroll jitter / vibration** when scrolling down from the top while the header & motto are visible (`ReachableMessagesLayout` now updates header height and sibling offsets synchronously on the same frame instead of deferring to `postOnAnimation`, eliminating the nested-scroll feedback loop).
- Added a **"Show header motto"** toggle in **Themes → Your inbox** and collapsed `textoSubtitle` cleanly (`View.GONE`) whenever the motto is hidden or empty so no blank whitespace remains.
- Fixed **MIUI / HyperOS / OEM conversation flash-close** where opening a message thread could silently exit if the initial async Realm lookup emitted an invalid proxy: added a synchronous fallback recovery in `ComposeViewModel`, hardened `QkThemedActivity` OEM window calls, and added a **Permissions & OEM Health Manager** in **Settings → Privacy & Security** with one-tap shortcuts for Android permissions, Default SMS, Battery optimization, and MIUI/HyperOS/ColorOS permission editors.
- Added **1-tap Pin / Unpin** directly to conversation long-press actions (alongside existing multi-select pinning) and **Pin to top** (`📌`) in the **Contacts** directory.
- Added **Send Contact via Plain SMS** (`ContactSmsFormatter`): choose between plain SMS text or MMS contact card (vCard) when sharing a contact, or set a default in **Settings → SMS & MMS → Share contacts as**.
- Added **Emoji Reactions** (`MessageReactionBar`): long-press any message bubble to react with quick emojis (`👍 ❤️ 😂 😮 😢 🙏 👎 🔥`), displaying reaction pills immediately and sending Google Messages / iOS-compatible SMS reactions.
- Resolved the **long-press conflict** between selecting a single message and selecting partial text inside a message: long-pressing a bubble now cleanly selects the full message with 1-tap **Delete message** (single message only) and **Select text** (opens a native selectable-text dialog) right on the floating action bar.
- Added manual **Empty recycle bin now** (and per-message **Delete permanently**) inside the Recycle Bin so you don't have to wait for 30/60/90-day expiry cycles.
- Added an optional **floating Archive button** on the Inbox screen (enabled by default; long-press it or visit **Settings → Inbox & Groups** / **Themes → Navigation & groups** to toggle).

## 1.8.8 — 24 December 2026

- Added **Archive & Hide (Private Vault) for entire SMS groups**: long-press any group tab (or tap the active tab) to move an entire group to **Archive** or **Private Vault** — keeping the exact same card-tab group layout in Inbox, Archive, and Private Vault, and automatically routing new incoming messages for that group into its archived or hidden section.
- Added **Group tabs in Archive and Private Vault** so archived and locked conversations can be browsed, filtered, muted, marked read, and organized by group just like the main inbox.
- Added an option to **hide or show the `"All"` group tab** (available from Group Actions, Settings → Inbox & Groups, and Themes → Navigation & groups).
- Added an offline **Carrier & Ads** auto-filter (`SmsClassifier`) that detects carrier/telecom promotional blasts, USSD bundle offers, and ad campaigns while keeping Mobile Money/Banking in Finance and OTPs in Codes.
- Added a built-in **GitHub Release Auto-Updater** (`GitHubUpdater`) that checks `Addymore/Texto` releases (daily or on demand from Settings/About) and offers one-tap in-app APK download & install.
- Reorganized **Settings** into 6 clean, non-redundant sections (removing duplicate Theme/Black/Text-size rows) and cleaned up **Themes** by removing the duplicate `Accent tint` finish, adding an **OLED tinted** card finish, and hiding irrelevant card/gradient sub-options dynamically.

## 1.8.7 — 23 December 2026

- Added **drag-to-reorder SMS group tabs**: long-press and slide any group card tab on top of another to reorder tabs smoothly in real time.
- Added **delete & restore groups** for both built-in and custom groups (deleted groups keep their names and manual sender assignments and can be restored in one tap from the `Restore` chip or group menu).
- Added practical group tools when tapping an active group tab: **Mark all read in group**, **Mute / Unmute notifications per group** (`🔇` indicator), **Rename**, **Delete**, and **Restore**, plus **batch Move to group** in the multi-select inbox toolbar.
- Improved **OTP Copy** on notifications so **`Copy <code>`** is always available even when the app or device is locked (including under OxygenOS App Lock or hidden-preview lockscreen modes).
- Upgraded `targetSdk` to **Android 14 (API 34)** with API 33+ `registerReceiver` export flags and `dataSync` foreground service declarations, replaced deprecated `ViewModelProviders` with `ViewModelProvider`, switched filtered group list updates to **`DiffUtil`**, closed remaining background `Realm` instances, and skipped redundant cold-start Realm write loops.

## 1.8.6 — 23 December 2026

- Added automatic & manual **SMS Grouping** with card-styled horizontal tabs directly below the **Texto** header (`All`, `Personal`, `Finance`, `Codes`, `Updates`, plus custom user groups via `+ Group`).
- Each group card tab follows your chosen Texto card finish, shape, accent color, and theme, with live conversation counts and unread indicator dots.
- Added **`Move to group…`** to the conversation long-press action menu so any inbox thread can be manually assigned to a built-in or custom group (persisting for future messages from that sender) or reset to automatic grouping.
- Long-press custom group tabs to rename or delete them, or long-press any built-in tab / visit **Themes → Navigation** to toggle group tabs and automatic smart grouping.

## 1.8.5 — 12 December 2026

- Fixed conversation threads failing to open when tapped in Inbox, Archived, or Search on Android 14–17 / OxygenOS (including with App Lock enabled): replaced `Application`-context `FLAG_ACTIVITY_NEW_TASK` launches in `QkNavigator`, `ConversationsAdapter`, and `SearchAdapter` with direct foreground `Activity.startActivity()` launches so Android/OxygenOS never silently drops or re-routes in-app navigation.

## 1.8.4 — 11 December 2026

- Added a non-intrusive, theme-aware **Quiet In-App Banner** in conversations (`InAppMessageBanner`, configurable under *Themes → Messages & motion*): incoming messages from other threads appear as a compact top card pill (with one-tap view or OTP copy) instead of interrupting your reading flow with full heads-up overlays or `QkReply` popups.
- Added **Async Precomputed Text & Span Caching** (`PrecomputedTextCompat` native glyph warmup + 256-entry thread-safe `LruCache` in `MessagesAdapter`) so URL/phone Linkify and long SMS layouts run off the UI thread for locked 120 Hz scrolling.
- Added a floating **Jump-to-Bottom Pill** (`JumpToBottomPill`) in conversations that preserves your scroll position when reading older messages and morphs into an accent *"New message ↓"* badge when new messages arrive below.
- Added 100% offline **One-Tap OTP / Verification Code Copy** (`OtpDetector` + `CopyOtpReceiver`) on notifications, on the quiet in-app banner, and as an inline *"Copy \<code\>"* chip inside incoming message bubbles.

## 1.8.3 — 11 December 2026

- Fixed conversation screen freezing when a new SMS notification arrives while reading an existing thread (resolved cross-thread managed `RealmObject` access in `ComposeViewModel`, root `LayoutTransition` + `ConstraintSet` layout thrashing in `ComposeActivity`, and `onResume`/`onPause` active-conversation tracking asymmetry).
- Eliminated main-thread UI stalls by caching `TextoPolicy` rules and country ISO lookups (avoiding per-frame `TelephonyManager` Binder IPC and `SharedPreferences` allocations), caching `SpeechRecognizer` availability, and skipping synchronous `Realm.refresh()` on the UI thread.
- Prevented re-entrant `RecyclerView` adapter observer mutations and inbox scroll jumps on incoming messages, avoided fixed-size layout suppression on the collapsible inbox list, and skipped redundant `markRead` Realm/ContentProvider writes when threads are already read.
- Closed background Realm instances cleanly across notification, shortcut, and incoming SMS/MMS workers and rate-limited dynamic shortcut refreshes to keep incoming message notifications fast and memory-lean.

## 1.8.2 — 26 November 2026

- Always return to normal messages (Inbox) when leaving Texto from Archive or Locked messages.
- Two-finger pull-down and Lock actions now propose setting up Fingerprint/PIN directly in place when no PIN is configured, and no longer display any visible hint about the private gesture on the inbox header.
- Replaced the unstyled top-right overflow popup with a modern, theme-aware card-styled menu (`Settings`, `Themes & cards`, `Swipe actions`, `Privacy & protection`).
- Added `Lock` as a configurable Swipe Right / Swipe Left option alongside `Archive`, `Delete`, and other conversation swipe actions, with locale-safe label fallback.
- Fixed potential negative-index `notifyItemChanged(-1)` and `NO_POSITION` click edge cases in `MenuItemAdapter`, and ensured `NavItem.INBOX` resets reliably from any page.

## 1.8.1 — 24 October 2026

- Fixed message bubbles bypassing the chosen card finish under OEM presets. SMS and MMS surfaces now use the same renderer as other cards, including outlines, gradients, shapes and no-card mode.
- Custom sent/received colors remain available and now retain the selected finish and borders.
- Fixed the Privacy navigation row using different icon/text spacing and height from other drawer entries, and applied contrast-safe icon tints across all drawer items and swipe action cards.
- Unified standalone screens (`Privacy & protection`, `Recycle bin`, `Unlock`, `Contacts`, `Contact profile`) with pure-black night mode, Material You dynamic colors, matching system bar lightness/backgrounds and high-refresh preferences.
- Reorganized Settings into user-priority order (`Appearance`, `Privacy & security`, `Inbox & contacts`, `Messaging & MMS`, `General`) with live status summaries (`Themes, cards & navigation`, `Privacy & protection`, `Dialing country code`), and refined `Themes` with card-styled switches and conditional artwork/color reset rows.
- Fixed `Archived` state resetting to `Inbox` when toggling `Unread at the top`, speech-to-text drag-offset initialization check, accent-insensitive search highlight bounds, `TypedArray` resource leaks, unlock completion timing during dialog transitions, early conversation privacy guard in `ContactProfileActivity`, and cropped artwork file cleanup.
- Moved MMS audio metadata extraction off the UI thread with in-memory part caching across audio, file and vCard attachments, reused `ScrollView` content in `Themes` without window re-inflation, coalesced `Contacts` header collapse to animation frames with stable adapter IDs, and avoided main-thread launcher bitmap decoding on API 28+.
- Added rendered-pixel parity checks against shared cards and drawer alignment regression coverage.

## 1.8.0 — 20 October 2026

- Added 13 OEM-inspired launcher icons plus the original Texto icon: Samsung, Pixel/Google, OPPO, OnePlus, realme, Xiaomi, Huawei, HONOR, vivo, Motorola, Nothing, Sony and ASUS. Adaptive and Android themed-icon variants are included. These are independently drawn interpretations, not stock OEM assets.
- Added separate sent/received bubble colors, automatic readable text/link colors, message font and line spacing, card border thickness and gradient direction.
- Settings buttons and preference rows now share 24 dp icons and aligned text columns, including right-to-left layouts. Text can wrap without squeezing its icon.
- New controls update the preview and shared rendering. No-card mode takes priority; OEM presets save/restore the custom controls. Existing themes and the original icon stay unchanged until you choose otherwise.
- Rechecked QUIK master: no newer master fixes were available.

Both APK variants retain their existing signing identities. Choose release for normal use, or debug only to update a debug installation. Launcher icon refresh timing depends on your launcher. See VALIDATION.md for checks and limitations.


## 1.7.3 — 14 October 2026

- Restored QUIK-style native selectable message text and normal Android long-press timing. Removed the custom three-second timer, touch interception and accessibility-based activation.
- Android supplies word selection, handles and Copy. Whole-message actions remain available from “Select message” in the text toolbar and by holding outside the text body.
- Removed avoidable typeface assignments and drawing allocations; Contacts no longer relayouts its header once the scroll limit is reached.
- Contacts refreshes changed themes and respects configured bottom-bar visibility, selection and shortcuts. Section foregrounds use the shared readable theme color.
- Reviewed current QUIK master; it remains 02542049 with no newer master fixes to import.

## 1.7.2 — 14 October 2026

- OEM themes now apply consistently to sent and received SMS bubbles and MMS file, contact and audio surfaces, including custom card finishes and older saved presets.
- Sent messages retain their outgoing palette instead of falling back to incoming contact colors.
- Shared card surfaces and readable text now cover blocked messages, scheduled messages, contacts and the protected recycle bin. No-card mode also carries through these utilities.
- Settings and About rows have icons; controls follow the selected accent with contrast adjustment for very pale or dark colors. Removed leftover fixed-blue attachment and permission controls.
- Tap the version in About to reopen the installed version's actual changelog, even after it has been read.

## 1.7.1 — 14 October 2026

- Bounded notification, widget and sharing-shortcut avatars now release image requests and retain safe bitmap copies, reducing retained image resources on Android 15–17 and older supported versions. Full API 37 migration and physical-device certification remain pending.
- Unread badges, pinned and scheduled indicators have a reserved end column; previews and message totals cannot draw beneath them, including narrow screens and right-to-left layouts.
- A three-second hold selects a word directly inside the original message bubble. Native handles extend the selection for copying sentences or paragraphs; shorter holds retain message actions.
- Whole-message selection follows the bubble shape, including asymmetric OEM corners. Text-range highlights have softer corners.
- Expanded optional OEM profiles: coordinated palettes, header size/alignment/type, flat or floating conversation lists and navigation, preview density and distinct sent/received bubbles. Your existing theme remains the default; Apply and Restore preserve the previous appearance and palette.
- Rechecked QUIK master and Actions: no new reviewed master changes available.

## 1.7.0 — 14 October 2026

- Further reduced card padding, avatar size and vertical gaps without reducing fonts or preview lines. Read/unread rows share a recycling pool; unchanged text avoids repeat layout and returning to the inbox no longer forces a full redraw.

- Three-second message holds open a stable native text selector with word/paragraph handles and Copy selection.
- Phone links offer Open in dialer or Copy number, preserving the optional country-code setting.
- Protected dialogs inherit screenshot protection and close when their screen leaves the foreground.
- Search shows individual matching SMS/MMS previews and timestamps, newest first (up to 500), with full-text preview and selection. Locked, blocked and deleted messages stay excluded. Stale queries are cancelled.
- Configurable bottom bar: hide it entirely or choose up to five shortcuts; hidden during search.
- Your existing theme remains the default. OEM presets are grouped separately, require Apply, and can restore the previous card settings.
- Eight optional visual starting styles including Samsung, ColorOS/OxygenOS, Pixel, Xiaomi, Nothing, Motorola, Honor and vivo inspired presets.
- Explicit camera URI grants improve newer-Android compatibility. Android 17/OEM device certification is not claimed; compile/target SDK remains unchanged pending a full platform migration.

## 1.6.4 — 13 October 2026

- More compact conversation cards across all finishes and sizes: reduced padding, smaller avatars and unread badges, and tighter row spacing.
- Smaller message bubble padding and gaps; denser settings rows with readable text and accessible touch targets.
- Settings organized into General, Inbox & Contacts, SMS & MMS, Appearance and Privacy. Existing options and click actions are retained.
- Reuse unchanged conversation styling and message surfaces; cache link detection per recycled message view. Avoid redundant avatar remeasurement and full-list refreshes when a scheduled-thread marker changes.
- Header artwork reuses its drawing matrix between size changes.
- Reviewed QUIK master and Actions again; no new master changes since 02542049.

## 1.6.3 — 10 October 2026

- Archived conversations stay archived when new SMS/MMS arrive or replies are sent; existing archives receive persistent number rules.
- Locked and archived conversation menus offer explicit moves to inbox/archive, locking and recycle-bin actions.
- Privacy number lists use contact cards with photos or modern fallback avatars.
- Settings are grouped into GENERAL, APPEARANCE and PRIVACY with indented options and non-clickable headings.
- A visual color ring, intensity and brightness controls replace numeric-only custom color entry.
- Four additional card finishes (Pastel, Duotone, High contrast and Bold outline) and Square/Pill shapes share the app renderer.
- Header/background artwork supports drag-and-pinch cropping and preserves image proportions.
- Three-second text selection tolerates small finger movements, with a native read-only selection sheet when an OEM refuses inline selection.
- Reviewed QUIK changes through 02542049 and removed the unused billing version declaration; overlapping upstream premium-removal work is documented separately.

## 1.6.2 — 8 October 2026

- Message text bubbles now share the selected card finish and shape, including gradients, frosted and AMOLED styles; card size and spacing also apply inside conversations.
- File/contact attachments use the same surfaces and readable foreground colors. Photo/video corners follow the selected shape and grouping; No cards removes their rounding.
- Bottom navigation, settings card sizing and remaining theme/privacy/recycle-bin dialogs follow the shared appearance settings. Modal dialogs retain an opaque background with No cards for readability.
- Expanded message/link contrast regression coverage to all eight card finishes.

## 1.6.1 — 5 October 2026

- Apply No cards to settings, drawer rows, contacts, navigation, message bubbles and file/contact attachments. Keep modal dialogs opaque and controls identifiable.
- Add Aurora gradient, frosted glass and AMOLED outline finishes using the selected accent; no real-time blur or animation overhead.
- Restore the Privacy shield icon in the drawer and Settings.
- Use rounded Material dialogs for message details, link warnings, backup, blocking, scheduled messages and other utilities.
- Replace the inherited empty update window with actual Texto release notes, visible in every device language.
- Separate manual link spans from native text movement so a deliberate three-second hold can select individual words; shorter holds retain message selection.
- Open phone links directly in the dialer using the number displayed in the message. Add an optional country-code setting; no code is added by default.
- Let Android choose the refresh rate by default; the highest-rate override is now opt-in. The reported OnePlus freeze/reboot remains unconfirmed and is not claimed fixed.

## 1.6.0 — 4 October 2026

- Hold message text for three seconds to select text inside the bubble; a shorter long press selects the message for actions. Scrolling cancels the hold; normal link taps are preserved.
- Restyle the navigation drawer with tonal cards and icons using the selected accent; add a Privacy entry.
- Open ordinary Scheduled, Message management and Backup without PIN/fingerprint prompts. Exclude locked, archived and explicitly protected numbers from ordinary scheduled lists, backups, restores and cleanup.
- Add authenticated protected-number tools in Privacy, with automatic fingerprint prompt and PIN fallback. Scope backups/restores and manual deduplication to protected numbers. Background automatic cleanup only affects ordinary messages.
- Add small/medium/large conversation cards and a No cards list option, alongside existing spacing and preview controls.
- Use gradient initial avatars and geometric portraits when a contact has no photo; keep real contact photos.
- Customize the inbox title and motto; choose separate background and header artwork with a readability overlay. Images stay on-device and can be removed or reset.
- Publish separate signed release and debug APKs. The release package app.texto.sms installs separately from app.texto.sms.debug and does not inherit its privacy settings.

## 1.5.0 — 2 October 2026

- Refresh shared cards with a WA Enhancer 1.6.0-inspired tonal finish, fine outlines, compact icon badges and tinted Settings section headers. Existing accent choices remain available.
- Keep Messages and Themes on the bottom bar; move Settings access to the three-dot menu. Settings opens the full theme editor.
- Fix Backup, Message management and Scheduled screens closing with “This conversation is private.” When locked numbers exist, these screens now request fingerprint/PIN and resume after successful authentication. Cancellation keeps their content hidden.
- Add an email/share action for saved SMS backup files and instructions for restoring downloaded email attachments.
- Exclude MMS from the inherited SMS-only backup format instead of incorrectly converting it to SMS on restore. MMS attachment backup is not supported.
- Skip identical SMS records on repeated restores and report failed backup writes instead of showing completion.

## F-Droid packaging — 1.4.0 source revision

- Build unsigned release APKs without a private keystore; remove unused Google Services and Crashlytics build plugins.
- Add Texto store descriptions, icon, screenshots and an F-Droid build recipe.
- Replace inherited QUIK store metadata and generated repository indexes.
- Validate release builds and F-Droid metadata in CI.

Submitted for [F-Droid review](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/50918) on 2 October 2026. Acceptance, official build/signing and publication remain pending.


## 1.4.0 — 27 September 2026

- About now links to Texto source and changelog.
- Settings and scheduled-message cards share conversation styling; controls and date/time pickers use the selected accent on Android 11+.
- The legacy color picker turns off wallpaper/automatic colors when a global custom color is selected.
- SMS scrolling skips attachment adapters, MMS rows reuse adapters, and unchanged avatars avoid repeated photo loads.
- Fix unreadable phone numbers, email addresses and web links in conversation bubbles with dark, AMOLED or custom colors.
- Choose message and link foreground colors together from the actual bubble background, including recycled rows and private conversations.
- Correct selection highlights and handles to use resolved colors instead of a theme attribute ID.


## 1.3.0 — 2026-09-26

### Added
- A private inbox built from the normal conversation-card adapter, with live updates, private-only search and reachable Themes / More / Lock controls.
- Live conversation and bubble previews, eight accent palettes and validated custom hex colors.
- Neutral/tinted/outlined surfaces; compact/comfortable/airy spacing; hidden or one-to-three-line previews; optional avatars and totals; unread badge/dot choices.
- Direct appearance, AMOLED and text-size controls, plus an appearance-only reset.

### Changed
- Private SMS/MMS threads inherit the same theme settings and full conversation screen as normal messages.
- Public privacy notices indicate locked content without teaching the private-entry gesture.
- Wallpaper accents now feed the shared card/bubble color path while retaining explicit per-contact overrides.

### Fixed
- Preserve secure-window protection when the normal conversation screen resumes with a private thread.
- Improve contrast for theme headings, dialogs, custom accent controls and selected navigation.

### Release status
Development APK, debug-signed. Physical OnePlus 13, carrier SMS/MMS, Android 16/16 KB and full legacy-feature regression remain device checks. RCS is not implemented.

## 1.2.0 — 2026-09-26
- ColorOS-inspired cards, message totals and unread counters.
- Long-press archive, lock and recycle-bin actions.
- Themes bottom tab; Contacts moved to Settings.
- Protected recycle bin with restore and 30/60/90-day expiry.
- More deliberate private entry and automatic biometric authentication with PIN fallback.
- Frame-coalesced header motion, list prefetch and high-refresh preference.
- Corrected stale bin contents immediately after restoration.

## 1.1.0 — 2026-09-25
- Floating navigation, reachable inbox heading and photo-capable contacts.
- Authenticated private-message sessions and number-level lock/archive persistence.
- Hidden archive entry and Addymore developer/contact credits.

## 1.0.0 — 2026-09-24
- Initial local Texto fork from QUIK 4.3.7.
- Material 3 foundation, privacy rules, spam/block controls and app branding.
- Retained upstream SMS/MMS and messaging features.
