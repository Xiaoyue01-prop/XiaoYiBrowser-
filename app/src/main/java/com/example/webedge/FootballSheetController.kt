package com.example.webedge

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.animation.LinearInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.doOnLayout
import androidx.core.view.doOnPreDraw
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One shared sheet with the segmented control and section body in the same scroll. */
internal class FootballSheetController(
    private val activity: Activity,
    private val density: Float,
    isNight: () -> Boolean,
    foreground: Int,
    private val accent: Int,
    private val toast: (String) -> Unit,
    private val workerCompetitions: LiveSenseWorkerCompetitions = LiveSenseWorkerCompetitions(activity)
) {
    private val sheet = BrowserBottomSheet(activity, density, isNight, foreground, accent)
    private val data: LiveSenseData = LiveSenseSample
    private val store = LiveSenseStore(activity, data)
    private var page: Page? = null

    fun dismiss() = sheet.dismiss(immediate = true)

    fun show(eventKey: String? = null) {
        val fixture = LiveSenseStore.fixtureForKey(eventKey, data)
        page?.takeIf { sheet.isShowing }?.let { open ->
            if (fixture != null) open.openFixture(fixture)
            return
        }
        val open = Page(fixture)
        page = open
        sheet.show(
            "Live Sense",
            open.content,
            subtitle = "Dữ liệu mẫu · Offline",
            onDismiss = {
                open.dispose()
                if (page === open) page = null
            },
            onPageToneChanged = open::applyPageTone,
            onChromeReady = { chrome ->
                open.bindTitle(chrome.titleView)
                chrome.closeButton.setOnClickListener { open.closeFromButton() }
            },
            onCloseRequest = open::back
        )
        if (!sheet.isShowing) {
            open.dispose()
            page = null
        }
    }

    private enum class Section(val label: String) {
        SCHEDULE("Lịch đấu"), COMPETITIONS("Giải đấu"), FOLLOWING("Following")
    }

    private enum class Panel { MATCH_SEARCH, MATCH, SQUAD }
    private enum class Surface { CARD, BADGE }
    private inner class Page(initialFixture: SenseFixture?) {
        private val today = LocalDate.now()
        private val sampleDay = store.anchor(today)
        private var day = today
        private var section = Section.SCHEDULE
        private var panel: Panel? = initialFixture?.let { Panel.MATCH }
        private var fixture = initialFixture
        private var returnToSearch = false
        private var teamQuery = ""
        private var matchQuery = ""
        private var competition: LiveSenseWorkerCompetition? = null
        private var competitionView: LiveSenseCompetitionView? = null
        private val competitionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private var competitionLoad: Job? = null
        private var competitionNavigation: Job? = null
        private var competitionListScrollY = 0
        private var competitionFade: ValueAnimator? = null
        private var competitionLayout: OneShotPreDrawListener? = null
        private var outgoingBody: LinearLayout? = null
        private var sheetTitle: TextView? = null
        private var offlineTitle: CharSequence? = null
        private var input: EditText? = null
        private fun createBody() = column().apply { setPadding(dp(16), dp(4), dp(16), dp(18)) }
        private var body = createBody()
        private val control = GlassSystem.SegmentedControl(
            context = activity,
            density = density,
            isNight = GlassSystem.isDarkPage(),
            labels = Section.entries.map { it.label },
            initialIndex = section.ordinal,
            selectedColor = accent,
            normalColor = GlassSystem.pageSecondaryText(),
            trackFill = GlassSystem.createSegmentedTrack(28, density, GlassSystem.isDarkPage())
        ) { index -> changeSection(Section.entries[index]) }

        private val scrollColumn = column().apply {
            clipChildren = false
            clipToPadding = false
            addView(control.view, LinearLayout.LayoutParams(-1, dp(48)).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
                topMargin = dp(6)
                bottomMargin = dp(8)
            })
            addView(body, LinearLayout.LayoutParams(-1, -2))
        }

        private val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(scrollColumn, FrameLayout.LayoutParams(-1, -2))
        }

        val content = FrameLayout(activity).apply {
            isFocusableInTouchMode = true
            clipChildren = false
            // BrowserBottomSheet uses its first child for detent-aware scroll padding.
            addView(scroll, FrameLayout.LayoutParams(-1, -1))
            requestFocus()
        }

        init {
            control.view.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft) fitSectionLabels(right - left)
            }
            render()
        }

        // Reserve the usual hover scale within each cell, including at a large system font size.
        private fun fitSectionLabels(width: Int) {
            val defaultSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, activity.resources.displayMetrics)
            val paint = TextPaint(control.options.first().paint).apply { textSize = defaultSize }
            val longest = control.options.maxOf { paint.measureText(it.text.toString()) }
            val available = ((width - dp(8)).toFloat() / control.options.size - dp(6)).coerceAtLeast(1f)
            val size = defaultSize * minOf(1f, available / (longest * 1.12f))
            control.options.forEach { it.setTextSize(TypedValue.COMPLEX_UNIT_PX, size) }
        }

        private fun changeSection(next: Section, focusTeamSearch: Boolean = false, match: SenseFixture? = null) {
            hideInput()
            val dir = if (next == section) 0 else if (next.ordinal > section.ordinal) 1 else -1
            if (next != Section.COMPETITIONS) closeCompetitionDetail()
            section = next
            syncTitle()
            fixture = match
            panel = match?.let { Panel.MATCH }
            returnToSearch = false
            if (control.selectedIndex != next.ordinal) control.select(next.ordinal, animate = true)
            render(focusTeamSearch)
            AnimationSystem.springSectionReveal(body, dir, dp(16).toFloat())
        }

        fun openFixture(match: SenseFixture) = changeSection(Section.SCHEDULE, match = match)

        fun closeFromButton() {
            if (section == Section.COMPETITIONS) {
                // Stop updates immediately and let the existing fade finish under the close motion.
                competitionScope.cancel()
                sheet.dismiss()
            } else if (!back()) sheet.dismiss()
        }

        private fun closeCompetitionDetail() {
            competitionNavigation?.cancel()
            competitionLoad?.cancel()
            competition = null
            competitionView = null
        }

        fun back(): Boolean {
            if (section == Section.COMPETITIONS) {
                if (!competitionScope.isActive) return false
                if (competition != null) {
                    closeCompetitionDetail()
                    showCompetitionScreen(null, competitionListScrollY, animate = true)
                    return true
                }
                if (competitionNavigation?.isActive == true) {
                    competitionNavigation?.cancel()
                    return true
                }
                competitionScope.cancel()
                return false
            }
            val current = panel ?: return false
            hideInput()
            panel = if (current == Panel.MATCH && returnToSearch) Panel.MATCH_SEARCH else null
            render()
            return true
        }

        private fun render(focusSearch: Boolean = false) {
            finishCompetitionFade()
            input = null
            body.removeAllViews()
            when (panel) {
                Panel.MATCH_SEARCH -> renderMatchSearch()
                Panel.MATCH -> renderFixture(requireNotNull(fixture))
                Panel.SQUAD -> renderSquad()
                null -> when (section) {
                    Section.SCHEDULE -> renderSchedule()
                    Section.COMPETITIONS -> renderCompetitions()
                    Section.FOLLOWING -> renderFollowing()
                }
            }
            scroll.scrollTo(0, 0)
            if (focusSearch) input?.let(::focusInput)
        }

        fun dispose() {
            competitionScope.cancel()
            finishCompetitionFade()
        }

        fun bindTitle(title: TextView) {
            sheetTitle = title
            offlineTitle = title.text
        }

        private fun syncTitle() {
            val title = sheetTitle ?: return
            if (!title.text.startsWith("Live Sense\n")) return
            if (title.text.endsWith("Dữ liệu mẫu · Offline")) offlineTitle = title.text
            val original = offlineTitle ?: return
            if (section != Section.COMPETITIONS) {
                title.text = original
                return
            }

            // Change only the Live Sense subtitle and keep the shared header's styling and size.
            val subtitleStart = "Live Sense\n".length
            title.text = SpannableString("Live Sense\nGiải đấu").apply {
                if (original is Spanned) {
                    for (span in original.getSpans(subtitleStart, original.length, Any::class.java)) {
                        setSpan(span, subtitleStart, length, original.getSpanFlags(span))
                    }
                }
            }
        }

        fun applyPageTone(color: Int?) {
            syncTitle()
            control.applyPageTone(GlassSystem.isDarkPage(color), accent, GlassSystem.pageSecondaryText(color))
            fun update(view: View) {
                when (view.tag) {
                    Surface.CARD -> (view.background as GradientDrawable).setColor(GlassSystem.pageCardColor(color))
                    Surface.BADGE -> view.backgroundTintList = ColorStateList.valueOf(GlassSystem.pageSheetButtonColor(color))
                }
                if (view is EditText) view.setHintTextColor(GlassSystem.pageSecondaryText(color))
                if (view is ImageView) view.setColorFilter(GlassSystem.pagePrimaryText(color))
                if (view is LinearLayout) for (i in 0 until view.childCount) update(view.getChildAt(i))
                if (view is FrameLayout) for (i in 0 until view.childCount) update(view.getChildAt(i))
                view.invalidate()
            }
            update(body)
        }

        private fun renderSchedule() {
            val followed = store.followed()
            val fixtures = data.personalFixtures(followed)
            val dates = fixtures.map { it.date(sampleDay) }.distinct()
            val previous = adjacentFixtureDay(dates, day, forward = false)
            val next = adjacentFixtureDay(dates, day, forward = true)
            val navigation = row()
            navigation.addView(dayArrow(Icons.ARROW_BACK, "Ngày có trận trước", previous), square())
            navigation.addView(label(if (day == today) "Hôm nay" else day.format(liveSenseDateFormat), 14f, bold = true).apply {
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(0, -2, 1f))
            navigation.addView(dayArrow(Icons.ARROW_FORWARD, "Ngày có trận sau", next), square())
            navigation.addView(icon(Icons.SEARCH, "Tìm cặp đấu") {
                matchQuery = ""
                panel = Panel.MATCH_SEARCH
                render(focusSearch = true)
            }, square().apply { marginStart = dp(8) })
            body.addBlock(navigation)

            if (followed.isEmpty()) {
                body.addBlock(label("Chưa có đội đang theo dõi", 15f, secondary = true).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(24), 0, dp(4))
                })
                body.addBlock(button("Theo dõi đội yêu thích ngay ❤️") {
                    changeSection(Section.FOLLOWING, focusTeamSearch = true)
                })
                return
            }

            val matches = fixtures.filter { it.date(sampleDay) == day }
            if (matches.isEmpty()) body.addBlock(message("Ngày này chưa có trận của đội đang theo dõi"))
            matches.forEach { match ->
                body.addBlock(fixtureCard(match) { showFixture(match, fromSearch = false) })
            }
        }

        private fun dayArrow(path: String, description: String, date: LocalDate?) =
            icon(path, description) {
                if (date != null) {
                    day = date
                    render()
                }
            }.apply {
                isEnabled = date != null
                alpha = if (isEnabled) 1f else .35f
            }

        private fun renderMatchSearch() {
            val results = column()
            fun update() {
                results.removeAllViews()
                val matches = data.findFixtures(matchQuery)
                if (matches.isEmpty()) results.addBlock(message("Không tìm thấy cặp đấu"))
                matches.forEach { match ->
                    results.addBlock(fixtureCard(match) { showFixture(match, fromSearch = true) })
                }
            }
            val header = row()
            header.addView(backButton(), square().apply { marginEnd = dp(8) })
            header.addView(search("Tìm cặp đấu", matchQuery) {
                matchQuery = it
                update()
            }, LinearLayout.LayoutParams(0, -2, 1f))
            body.addBlock(header)
            body.addView(results)
            update()
        }

        private fun showFixture(match: SenseFixture, fromSearch: Boolean) {
            hideInput()
            fixture = match
            returnToSearch = fromSearch
            panel = Panel.MATCH
            render()
        }

        private fun renderFixture(match: SenseFixture) {
            subheading("Chi tiết trận")
            body.addBlock(fixtureCard(match))
            fun pinLabel() = if (store.isPinned(match)) "Bỏ ghim trận" else "Theo dõi trận"
            val action = button(pinLabel()).apply {
                click(this) {
                    val pinned = store.togglePin(match, sampleDay)
                    text = pinLabel()
                    toast(if (pinned) "Đã ghim trận vào orb" else "Đã bỏ ghim trận")
                }
            }
            body.addBlock(action)
        }

        private fun fixtureCard(match: SenseFixture, open: (() -> Unit)? = null) = card(column()).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(label(match.title, 15f, bold = true))
            addView(label(
                "${match.date(sampleDay).format(liveSenseDateFormat)} · ${match.time} · ${match.competition}",
                12f, secondary = true
            ).apply { setPadding(0, dp(3), 0, 0) })
            if (open != null) click(this, open)
        }

        private fun renderFollowing() {
            val results = column()
            fun update() {
                results.removeAllViews()
                val teams = data.findTeams(teamQuery)
                val followed = store.followed()
                if (teams.isEmpty()) results.addBlock(message("Không tìm thấy đội"))
                teams.forEach { results.addBlock(teamCard(it, it.id in followed)) }
            }
            body.addBlock(search("Tìm đội", teamQuery) {
                teamQuery = it
                update()
            })
            body.addView(results)
            update()
        }

        private fun teamCard(team: SenseTeam, followed: Boolean) = card(row()).apply {
            setPadding(dp(10), 0, dp(4), 0)
            minimumHeight = dp(50)
            addView(label(team.badge, 10f, bold = true).apply {
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.ic_live_sense_shield)
                backgroundTintList = ColorStateList.valueOf(GlassSystem.pageSheetButtonColor())
                tag = Surface.BADGE
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) })
            addView(label(team.name, 14f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            val heart = label("", 23f).apply { gravity = Gravity.CENTER }
            fun updateHeart(on: Boolean) {
                heart.text = if (on) "♥" else "♡"
                heart.isSelected = on
                heart.contentDescription = if (on) "Bỏ theo dõi ${team.name}" else "Theo dõi ${team.name}"
            }
            updateHeart(followed)
            click(heart) { updateHeart(store.toggleTeam(team.id)) }
            addView(heart, square())
            if (team.id == data.squadTeam.id) click(this) {
                hideInput()
                panel = Panel.SQUAD
                render()
            }
        }

        private fun renderSquad() {
            subheading(data.squadTeam.name)
            body.addBlock(label("Tổng mùa mẫu · Mọi đấu trường", 13f, secondary = true))
            tableRow("Cầu thủ", listOf("Bàn", "Kiến tạo"), header = true)
            data.squadTotals().forEach { player ->
                val mark = if (player.missing.isEmpty()) "" else "*"
                tableRow(
                    player.name,
                    listOf(player.goals?.let { "$it$mark" } ?: "—", player.assists?.let { "$it$mark" } ?: "—"),
                    note = player.missing.takeIf { it.isNotEmpty() }?.joinToString(
                        prefix = "$mark Thiếu dữ liệu ", separator = ", "
                    )
                )
            }
        }

        private fun selectCompetition(entry: LiveSenseWorkerCompetition, view: LiveSenseCompetitionView) {
            competitionNavigation?.cancel()
            if (competition == entry && competitionView == view) return
            competitionNavigation = competitionScope.launch {
                // Leave the old screen visible while disk cache is decoded off the main thread.
                val cached = entry.feed(view)?.let { workerCompetitions.cached(it) }
                val opening = competition == null
                if (opening) competitionListScrollY = scroll.scrollY
                competitionLoad?.cancel()
                competition = entry
                competitionView = view
                showCompetitionScreen(cached, scrollY = 0, animate = opening)
            }
        }

        private fun showCompetitionScreen(cached: LiveSenseWorkerData?, scrollY: Int, animate: Boolean) {
            finishCompetitionFade()
            val old = body
            val fade = animate && ValueAnimator.areAnimatorsEnabled() && old.isLaidOut && content.isAttachedToWindow
            if (fade) {
                val oldLocation = IntArray(2).also(old::getLocationInWindow)
                val hostLocation = IntArray(2).also(content::getLocationInWindow)
                val left = oldLocation[0] - hostLocation[0]
                val top = oldLocation[1] - hostLocation[1]
                val width = old.width
                val height = old.height
                scrollColumn.removeView(old)
                body = createBody().apply { alpha = 0f }
                scrollColumn.addView(body, LinearLayout.LayoutParams(-1, -2))

                // Keep the outgoing live views in their last viewport position, below the sheet chrome.
                old.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                content.overlay.add(old)
                old.layout(left, top, left + width, top + height)
                outgoingBody = old
            } else {
                body.removeAllViews()
            }

            renderCompetitions(cached)
            scroll.scrollTo(0, 0)
            if (fade || scrollY != 0) {
                competitionLayout = content.doOnPreDraw {
                    competitionLayout = null
                    scroll.scrollTo(0, scrollY)
                    if (fade) startCompetitionFade(old)
                }
            }
        }

        private fun startCompetitionFade(old: LinearLayout) {
            val incoming = body
            val hostLocation = IntArray(2).also(content::getLocationInWindow)
            val selectorLocation = IntArray(2).also(control.view::getLocationInWindow)
            val selectorBottom = selectorLocation[1] - hostLocation[1] + control.view.height
            // A restored scroll position can expose the selector over part of the previous page.
            val clipTop = (selectorBottom - old.top).coerceIn(0, old.height)
            val clipBottom = (content.height - old.top).coerceIn(clipTop, old.height)
            old.clipBounds = Rect(0, clipTop, old.width, clipBottom)
            val animator = AnimationSystem.floatTimeline(0f, 1f, 170L, LinearInterpolator()).apply {
                addUpdateListener {
                    val progress = it.animatedValue as Float
                    old.alpha = 1f - progress
                    incoming.alpha = progress
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (competitionFade === animation) {
                            competitionFade = null
                            finishCompetitionFade()
                        }
                    }
                })
            }
            competitionFade = animator
            animator.start()
        }

        private fun finishCompetitionFade() {
            competitionLayout?.removeListener()
            competitionLayout = null
            val animator = competitionFade
            competitionFade = null
            animator?.cancel()
            body.alpha = 1f
            outgoingBody?.let { content.overlay.remove(it) }
            outgoingBody = null
        }

        private fun renderCompetitions(cached: LiveSenseWorkerData? = null) {
            val selected = competition
            if (selected == null) {
                for (entry in LiveSenseWorkerCompetition.entries) {
                    body.addBlock(card(row()).apply {
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                        minimumHeight = dp(48)
                        addView(label(entry.label, 15f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
                        addView(ImageView(activity).apply {
                            setImageDrawable(PathIcon(Icons.ARROW_FORWARD, GlassSystem.pagePrimaryText()))
                        }, LinearLayout.LayoutParams(dp(20), dp(20)))
                        click(this) {
                            if (section == Section.COMPETITIONS && competition == null) {
                                selectCompetition(entry, entry.format.views.first())
                            }
                        }
                    })
                }
                return
            }

            subheading(selected.label)
            val view = requireNotNull(competitionView)
            val choices = selected.format.views
            val chooser = picker(view.label)
            click(chooser) {
                sheet.chooseMenu(chooser, selected.label, choices.map { it.label }, choices.indexOf(view)) { index ->
                    if (section == Section.COMPETITIONS && competition == selected && competitionView == view) {
                        selectCompetition(selected, choices[index])
                    }
                }
            }
            body.addView(chooser, LinearLayout.LayoutParams(-2, dp(46)).apply {
                gravity = Gravity.START
                bottomMargin = dp(8)
            })
            // Neither current feed contains named group tables. The AFF round labels are fixture labels.
            val feed = selected.feed(view)
            if (feed == null) {
                competitionLoad?.cancel()
                body.addBlock(message("Chưa có dữ liệu thống kê"))
                return
            }
            if (feed == LiveSenseWorkerFeed.AFF_FIXTURES && view == LiveSenseCompetitionView.GROUPS) {
                body.addBlock(label("Lịch và kết quả theo vòng", 14f, bold = true))
            }

            val status = column()
            val results = column()
            body.addView(status, LinearLayout.LayoutParams(-1, -2))
            body.addView(results, LinearLayout.LayoutParams(-1, -2))
            if (cached != null) renderWorkerData(results, view, cached)
            loadCompetition(feed, view, status, results, cached)
        }

        private fun loadCompetition(
            feed: LiveSenseWorkerFeed,
            view: LiveSenseCompetitionView,
            status: LinearLayout,
            results: LinearLayout,
            retained: LiveSenseWorkerData?
        ) {
            competitionLoad?.cancel()
            status.removeAllViews()
            if (retained == null) {
                status.addBlock(label("Đang tải dữ liệu…", 13f, secondary = true))
                val rowHeight = if (feed == LiveSenseWorkerFeed.C1_STANDINGS) 38 else 56
                repeat(3) {
                    status.addView(card(View(activity).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }), LinearLayout.LayoutParams(-1, dp(rowHeight)).apply { bottomMargin = dp(6) })
                }
            }

            competitionLoad = competitionScope.launch {
                val fresh = workerCompetitions.refresh(feed)
                if (retained == null) status.removeAllViews()
                if (fresh != null) {
                    if (fresh != retained) renderWorkerData(results, view, fresh)
                } else {
                    val text = when {
                        retained != null -> "Không cập nhật được · Đang hiển thị dữ liệu đã lưu"
                        feed == LiveSenseWorkerFeed.C1_KNOCKOUT -> "Chưa tải được sơ đồ loại trực tiếp"
                        else -> "Không tải được dữ liệu của giải"
                    }
                    status.addBlock(message(text))
                    status.addBlock(button("Thử lại") { loadCompetition(feed, view, status, results, retained) })
                }
            }
        }

        private fun renderWorkerData(results: LinearLayout, view: LiveSenseCompetitionView, data: LiveSenseWorkerData) {
            results.removeAllViews()
            when (data) {
                is LiveSenseWorkerData.Fixtures -> {
                    val rounds = when (view) {
                        LiveSenseCompetitionView.GROUPS -> data.rounds.filter { affGroupStageRound.matches(it.name.trim()) }
                        LiveSenseCompetitionView.KNOCKOUT -> data.rounds.filter {
                            it.name.trim().lowercase(Locale.ROOT) in setOf("quarter-finals", "semi-finals", "final")
                        }
                        else -> data.rounds
                    }
                    if (rounds.isEmpty()) {
                        val empty = if (view == LiveSenseCompetitionView.GROUPS) "Chưa có dữ liệu vòng bảng"
                            else "Chưa có dữ liệu vòng loại trực tiếp"
                        results.addBlock(message(empty))
                    }
                    for (round in rounds) {
                        results.addBlock(label(round.name, 14f, bold = true))
                        for (match in round.matches) {
                            results.addBlock(competitionCard().apply {
                                addMatch(match)
                            })
                        }
                    }
                }
                is LiveSenseWorkerData.Standings -> {
                    tableRow("Đội", listOf("Tr", "HS", "Điểm"), header = true, target = results)
                    data.rows.forEach { entry ->
                        val difference = if (entry.goalDifference > 0) "+${entry.goalDifference}" else entry.goalDifference.toString()
                        tableRow(
                            "${entry.rank}. ${entry.team}",
                            listOf(entry.played.toString(), difference, entry.points.toString()),
                            target = results
                        )
                    }
                }
                is LiveSenseWorkerData.Knockout -> for (round in data.rounds) {
                    results.addBlock(label(round.stage.label, 14f, bold = true))
                    for (tie in round.ties()) {
                        val first = tie.legs.first()
                        results.addBlock(competitionCard().apply {
                            if (tie.legs.size == 1) {
                                addMatch(first)
                            } else {
                                addView(label(matchName(first), 14f, bold = true))
                                tie.aggregate?.let { addView(label("Tổng tỉ số ${scoreText(it)}", 14f, bold = true)) }
                                tie.legs.forEachIndexed { index, match ->
                                    val leg = if (tie.legs.size == 2 && round.stage != LiveSenseKnockoutStage.FINAL)
                                        if (index == 0) "Lượt đi" else "Lượt về"
                                    else "Trận"
                                    addMatch(match, leg)
                                }
                            }
                        })
                    }
                }
            }
        }

        private fun competitionCard() = card(column()).apply { setPadding(dp(12), dp(9), dp(12), dp(9)) }

        private fun matchName(match: LiveSenseWorkerData.Match) =
            "${match.home?.name ?: "CXD"} – ${match.away?.name ?: "CXD"}"

        private fun scoreText(score: LiveSenseWorkerData.Score): String? =
            if (score.home != null && score.away != null) "${score.home} – ${score.away}" else null

        private fun LinearLayout.addMatch(match: LiveSenseWorkerData.Match, leg: String? = null) {
            val score = scoreText(match.score)
            val heading = listOfNotNull(leg, matchName(match), score.takeIf { leg != null }).joinToString(" · ")
            addView(label(heading, if (leg == null) 14f else 13f, bold = leg == null))
            if (leg == null && score != null) addView(label(score, 14f, bold = true))
            val zone = ZoneId.systemDefault()
            val details = mutableListOf(match.kickoff.atZoneSameInstant(zone).format(competitionDateFormat))
            when (match.status) {
                "PST" -> details.add("Hoãn")
                "CANC" -> details.add("Hủy")
                "ABD" -> details.add("Bỏ dở")
            }
            match.penalties?.let(::scoreText)?.let { details.add("Luân lưu $it") }
            addView(label(details.joinToString(" · "), 12f, secondary = true))
        }

        private fun tableRow(
            name: String,
            values: List<String>,
            header: Boolean = false,
            note: String? = null,
            target: LinearLayout = body
        ) {
            val entry = row().apply { setPadding(dp(8), dp(6), dp(8), dp(6)); minimumHeight = dp(38) }
            entry.addView(column().apply {
                addView(label(name, 13f, bold = header))
                if (note != null) addView(label(note, 11f, secondary = true))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            values.forEach {
                entry.addView(label(it, 12f, bold = header).apply { gravity = Gravity.CENTER },
                    LinearLayout.LayoutParams(dp(if (values.size == 2) 58 else 41), -2))
            }
            target.addBlock(if (header) entry else card(entry), gap = 4)
        }

        private fun subheading(title: String) {
            val row = row()
            row.addView(backButton(), square().apply { marginEnd = dp(10) })
            row.addView(label(title, 16f, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            body.addBlock(row)
        }

        private fun backButton() = icon(Icons.ARROW_BACK, "Quay lại") { back() }

        private fun search(hint: String, current: String, onChanged: (String) -> Unit) = EditText(activity).apply {
            this.hint = hint
            setText(current)
            setSelection(text.length)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
            textSize = 15f
            GlassSystem.setGlassTextPalette(this)
            setHintTextColor(GlassSystem.pageSecondaryText())
            setPadding(dp(14), 0, dp(14), 0)
            minimumHeight = dp(46)
            card(this)
            doAfterTextChanged { onChanged(it?.toString().orEmpty()) }
            input = this
        }

        private fun focusInput(field: EditText) {
            field.doOnLayout {
                if (field !== input || !sheet.isShowing || !field.requestFocus()) return@doOnLayout
                field.requestRectangleOnScreen(Rect(0, 0, field.width, field.height), true)
                field.post {
                    if (field === input && field.hasFocus() && field.isAttachedToWindow) {
                        field.windowInsetsController?.show(WindowInsets.Type.ime())
                    }
                }
            }
        }

        private fun hideInput() {
            input?.takeIf { it.hasFocus() }?.let { field ->
                field.windowInsetsController?.hide(WindowInsets.Type.ime())
                content.requestFocus()
            }
        }
    }

    private val affGroupStageRound = Regex("""Group Stage(?:\s*-\s*[1-9][0-9]*)?""", RegexOption.IGNORE_CASE)
    private val competitionDateFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy · HH:mm", Locale.forLanguageTag("vi"))

    private fun dp(value: Int) = (value * density + .5f).toInt()
    private fun column() = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun square() = LinearLayout.LayoutParams(dp(46), dp(46))

    private fun LinearLayout.addBlock(view: View, gap: Int = 8) {
        addView(view, view.sheetItemParams().apply { bottomMargin = dp(gap) })
    }

    private fun label(value: String, size: Float, secondary: Boolean = false, bold: Boolean = false) =
        TextView(activity).apply {
            text = value
            textSize = size
            GlassSystem.setGlassTextPalette(this, secondary)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun message(value: String) = label(value, 14f, secondary = true).apply {
        gravity = Gravity.CENTER
        setPadding(0, dp(18), 0, dp(10))
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
    }

    private fun <T : View> card(view: T): T = view.apply {
        background = rounded(GlassSystem.pageCardColor(), 14)
        tag = Surface.CARD
    }

    private fun click(view: View, action: () -> Unit) {
        AnimationSystem.press(view, Constants.PRESS_SCALE_BTN)
        view.setOnClickListener { action() }
    }

    private fun button(value: String, action: (() -> Unit)? = null) = SheetActionButton(activity).apply {
        text = value
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        GlassSystem.setGlassTextPalette(this)
        setSurface(GlassSystem.sheetControlBackground(density))
        if (action != null) click(this, action)
    }

    private fun picker(value: String) = label(value, 14f, bold = true).apply {
        gravity = Gravity.CENTER
        minimumHeight = dp(44)
        setPadding(dp(12), dp(6), dp(10), dp(6))
        Icons.applyPickerChevron(this, density, GlassSystem.pageSecondaryText())
        background = GlassSystem.sheetControlBackground(density)
    }

    private fun icon(path: String, description: String, action: () -> Unit) = ImageView(activity).apply {
        setImageDrawable(PathIcon(path, GlassSystem.pagePrimaryText()))
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = GlassSystem.sheetControlBackground(density)
        contentDescription = description
        click(this, action)
    }
}
