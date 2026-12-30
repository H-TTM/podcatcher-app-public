package app.podcatcher.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.podcatcher.ads.CostEntry
import kotlinx.coroutines.flow.StateFlow
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

private enum class Period(val label: String, val bars: Int) { DAY("Days", 14), WEEK("Weeks", 12), MONTH("Months", 12) }

/** Start date of the day, week (Monday) or month that [date] falls in. */
private fun Period.start(date: LocalDate): LocalDate = when (this) {
    Period.DAY -> date
    Period.WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    Period.MONTH -> date.withDayOfMonth(1)
}

private fun Period.step(date: LocalDate, n: Long): LocalDate = when (this) {
    Period.DAY -> date.plusDays(n)
    Period.WEEK -> date.plusWeeks(n)
    Period.MONTH -> date.plusMonths(n)
}

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM")
private val shortDay = DateTimeFormatter.ofPattern("d")
private val shortMonth = DateTimeFormatter.ofPattern("MMM")
private val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy")
private val timeFmt = DateTimeFormatter.ofPattern("d MMM, HH:mm")

private fun Period.title(start: LocalDate): String = when (this) {
    Period.DAY -> start.format(dayFmt)
    Period.WEEK -> "Week of " + start.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
    Period.MONTH -> start.format(monthFmt)
}

private fun Period.barLabel(start: LocalDate): String = when (this) {
    Period.DAY, Period.WEEK -> start.format(shortDay)
    Period.MONTH -> start.format(shortMonth).take(1)
}

private fun money(usd: Double) = app.podcatcher.ads.Gbp.format(usd)

private data class Bucket(val start: LocalDate, val entries: List<CostEntry>, val saved: (CostEntry) -> Long = { 0 }) {
    val cost get() = entries.sumOf { it.usage.costUsd }
    val checks get() = entries.sumOf { it.checks }
    val adMs get() = entries.sumOf(saved)
    /** Average time from asking to ads being skipped, over checks that recorded it. */
    val avgReadyMs: Long get() = readyTimes(entries).let { if (it.isEmpty()) 0 else it.average().toLong() }
}

/** Wait from the download finishing to ad-free listening (an early check of the start can make it 0). */
private fun readyTimes(entries: List<CostEntry>) = entries.mapNotNull { e ->
    e.times?.let { t -> if (t.listenMs != null) t.listenMs else t.totalMs.takeIf { it > 0 } }
}

/** "42s" or "3m 29s", for check times. */
private fun waitText(ms: Long): String {
    val s = (ms + 500) / 1000
    return if (s < 60) "${s}s" else "${s / 60}m ${s % 60}s"
}

private enum class Metric(val label: String) { COST("Cost"), TIME("Time to skip ads") }

/** Ad time to count for each entry: an episode checked again only counts its latest check. */
private fun savedTime(entries: List<CostEntry>): (CostEntry) -> Long {
    val latest = entries.filter { it.episodeId.isNotEmpty() }.groupBy { it.episodeId }.mapValues { (_, l) -> l.maxOf { it.at } }
    return { e -> if (e.episodeId.isEmpty() || latest[e.episodeId] == e.at) e.adMs else 0 }
}

private fun duration(ms: Long): String {
    val m = ms / 60_000
    return when {
        m >= 60 -> "${m / 60}h ${m % 60}m"
        m >= 1 -> "${m}m ${(ms / 1000) % 60}s"
        else -> "${ms / 1000}s"
    }
}

/** Cost per minute of ads removed, e.g. "0.6p a minute of ads". */
private fun perAdMinute(usd: Double, adMs: Long) = if (adMs < 1000) null else money(usd / (adMs / 60_000.0)) + " a minute of ads"

@Composable
fun CostsScreen(entriesFlow: StateFlow<List<CostEntry>>) {
    val entries by entriesFlow.collectAsStateWithLifecycle()
    var period by rememberSaveable { mutableStateOf(Period.WEEK) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) } // ISO start date of the chosen period
    var metric by rememberSaveable { mutableStateOf(Metric.COST) }
    val zone = remember { ZoneId.systemDefault() }

    val saved = remember(entries) { savedTime(entries) }
    val buckets = remember(entries, period) {
        entries.groupBy { period.start(Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate()) }
            .map { (start, list) -> Bucket(start, list.sortedByDescending { it.at }, saved) }
            .sortedByDescending { it.start }
    }
    val byStart = buckets.associateBy { it.start }
    val current = period.start(LocalDate.now(zone))
    val chart = (period.bars - 1 downTo 0).map { back ->
        val start = period.step(current, -back.toLong())
        byStart[start] ?: Bucket(start, emptyList())
    }
    val chosen = selected?.let { LocalDate.parse(it) }?.let { byStart[it] ?: Bucket(it, emptyList()) }
    val total = entries.sumOf { it.usage.costUsd }
    val totalAdMs = entries.sumOf(saved)

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
        item {
            Text("Ad-skipping costs", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Estimated from each provider's published prices in dollars, shown in pounds at today's exchange rate " +
                    "(£%.2f to the dollar). Your provider's billing page has the exact figures.".format(app.podcatcher.ads.Gbp.perUsd),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                Modifier.fillMaxWidth().padding(vertical = 16.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(16.dp),
            ) {
                Text("Total spent", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(app.podcatcher.ads.Gbp.formatPounds(total), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.SemiBold)
                val n = entries.sumOf { it.checks }
                Text(
                    if (n == 0) "No episodes checked yet"
                    else "$n check${if (n == 1) "" else "s"} · about ${money(total / n)} each",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val ready = readyTimes(entries)
                if (ready.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text("Time to skip ads", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${waitText(ready.average().toLong())} on average", style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold)
                    Text(
                        "From download finishing to ad-free listening · latest ${waitText(ready.last())}" +
                            " · fastest ${waitText(ready.min())}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (totalAdMs > 0) {
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Text("Ads removed", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(duration(totalAdMs), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    perAdMinute(total, totalAdMs)?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Period.entries.forEachIndexed { i, p ->
                    SegmentedButton(
                        selected = period == p,
                        onClick = { period = p; selected = null },
                        shape = SegmentedButtonDefaults.itemShape(i, Period.entries.size),
                    ) { Text(p.label) }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.padding(bottom = 8.dp)) {
                Metric.entries.forEach { m ->
                    androidx.compose.material3.FilterChip(
                        selected = metric == m, onClick = { metric = m }, label = { Text(m.label) },
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
            }
            CostChart(chart, period, chosen?.start, metric) { start ->
                selected = if (chosen?.start == start) null else start.toString()
            }
            Spacer(Modifier.height(16.dp))
        }

        if (chosen == null) {
            item {
                Text("By ${period.label.lowercase().dropLast(1)}", style = MaterialTheme.typography.titleMedium)
                Text("Tap a bar or a row to see its episodes.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TableHeader(listOf("Period", "Checks", if (metric == Metric.TIME) "Avg time" else "Ads", "Cost"))
            }
            if (buckets.isEmpty()) item { EmptyRow() }
            items(buckets, key = { it.start.toString() }) { b ->
                val third = if (metric == Metric.TIME) b.avgReadyMs.takeIf { it > 0 }?.let(::waitText) ?: "–"
                    else if (b.adMs > 0) duration(b.adMs) else "–"
                TableRow(listOf(period.title(b.start), b.checks.toString(), third, money(b.cost))) {
                    selected = b.start.toString()
                }
            }
            val podcasts = entries.filter { it.podcastTitle.isNotBlank() }.groupBy { it.podcastTitle }
                .map { (name, list) -> Triple(name, list, readyTimes(list)) }
                .sortedByDescending { (_, list, _) -> list.size }
            if (podcasts.isNotEmpty()) {
                item {
                    Text("By podcast", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp))
                    Text("Average time from download to ads being skipped, and average cost, per check.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TableHeader(listOf("Podcast", "Checks", "Avg time", "Avg cost"))
                }
                items(podcasts, key = { "podcast:${it.first}" }) { (name, list, ready) ->
                    TableRow(listOf(
                        name, list.sumOf { it.checks }.toString(),
                        if (ready.isEmpty()) "–" else waitText(ready.average().toLong()),
                        money(list.sumOf { it.usage.costUsd } / list.sumOf { it.checks }.coerceAtLeast(1)),
                    )) {}
                }
            }
        } else {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(period.title(chosen.start), style = MaterialTheme.typography.titleMedium)
                        Text("${chosen.checks} check${if (chosen.checks == 1) "" else "s"} · ${money(chosen.cost)}" +
                            (if (chosen.adMs > 0) " · ${duration(chosen.adMs)} of ads" else ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { selected = null }) { Text("Show all") }
                }
                TableHeader(listOf("Episode", "When", "Cost"))
            }
            if (chosen.entries.isEmpty()) item { EmptyRow() }
            items(chosen.entries, key = { "${it.at}:${it.episodeId}" }) { e ->
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(e.episodeTitle, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val sub = listOfNotNull(
                            "Eval run".takeIf { e.source == "EVAL_RUN" },
                            e.podcastTitle.takeIf { it.isNotBlank() },
                            e.adMs.takeIf { it > 0 }?.let { "${duration(it)} of ads" },
                            e.times?.let { t -> t.listenMs ?: t.totalMs.takeIf { it > 0 } }?.let { "ready in ${waitText(it)}" },
                        )
                        if (sub.isNotEmpty()) Text(sub.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(Instant.ofEpochMilli(e.at).atZone(zone).format(timeFmt), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
                    Text(money(e.usage.costUsd), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(64.dp))
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun CostChart(bars: List<Bucket>, period: Period, selected: LocalDate?, metric: Metric, onSelect: (LocalDate) -> Unit) {
    val value: (Bucket) -> Double = { b -> if (metric == Metric.COST) b.cost else b.avgReadyMs.toDouble() }
    val max = bars.maxOfOrNull(value)?.takeIf { it > 0 } ?: 0.01
    val barColor = MaterialTheme.colorScheme.primary
    val dimColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    val track = MaterialTheme.colorScheme.surfaceVariant
    Text(
        if (metric == Metric.COST) "Highest: ${money(bars.maxOf { it.cost })}"
        else "Average time to skip ads · longest ${waitText(bars.maxOf { it.avgReadyMs })}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Canvas(
        Modifier.fillMaxWidth().height(140.dp).padding(top = 4.dp).pointerInput(bars) {
            detectTapGestures { pos ->
                val i = (pos.x / (size.width / bars.size)).toInt().coerceIn(0, bars.size - 1)
                onSelect(bars[i].start)
            }
        },
    ) {
        val slot = size.width / bars.size
        val w = slot * 0.6f
        bars.forEachIndexed { i, b ->
            val x = i * slot + (slot - w) / 2
            drawRoundRect(track, Offset(x, 0f), Size(w, size.height), CornerRadius(6f))
            val h = (value(b) / max).toFloat() * size.height
            if (h > 0) drawRoundRect(
                if (selected == null || selected == b.start) barColor else dimColor,
                Offset(x, size.height - h), Size(w, h), CornerRadius(6f),
            )
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        bars.forEach { b ->
            Text(period.barLabel(b.start), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
    Text(
        when (period) {
            Period.DAY -> "Last 14 days"
            Period.WEEK -> "Last 12 weeks (labelled by the Monday)"
            Period.MONTH -> "Last 12 months"
        },
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
/** Column widths after the first (which takes the rest): 3 columns = When, Cost; 4 = Checks, Ads, Cost. */
private fun widths(n: Int) = if (n == 3) listOf(96.dp, 64.dp) else listOf(52.dp, 72.dp, 64.dp)

@Composable
private fun TableHeader(cols: List<String>) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp)) {
        Text(cols[0], Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        cols.drop(1).zip(widths(cols.size)).forEach { (c, w) ->
            Text(c, Modifier.width(w), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    HorizontalDivider()
}

@Composable
private fun TableRow(cells: List<String>, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(cells[0], Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        cells.drop(1).zip(widths(cells.size)).forEach { (c, w) -> Text(c, Modifier.width(w), style = MaterialTheme.typography.bodyMedium) }
    }
    HorizontalDivider()
}

@Composable
private fun EmptyRow() {
    Text("Nothing here yet.", Modifier.padding(vertical = 16.dp), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
