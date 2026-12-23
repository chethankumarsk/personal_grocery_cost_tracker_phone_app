package dev.groceryledger.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.groceryledger.R
import dev.groceryledger.domain.date.DateRanges
import dev.groceryledger.domain.history.PriceHistory
import dev.groceryledger.domain.history.PriceHistoryCalculator
import dev.groceryledger.domain.history.PriceStats
import dev.groceryledger.domain.history.formatPercentTenths
import dev.groceryledger.domain.model.Expense
import dev.groceryledger.domain.money.Money
import dev.groceryledger.ui.PriceHistoryUiState
import java.time.LocalDate

private data class ChartPoint(
    val date: LocalDate,
    val valuePaise: Long,
)

@Composable
fun PriceHistorySheet(
    state: PriceHistoryUiState,
    onDismiss: () -> Unit,
    onEditEntry: (Expense) -> Unit,
) {
    BackHandler(enabled = true) { onDismiss() }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = state.name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.close),
                    )
                }
            }

            val history = state.history
            when {
                history == null -> LoadingState()
                history.points.isEmpty() -> EmptyState()
                else -> HistoryContent(
                    history = history,
                    onEditEntry = onEditEntry,
                )
            }
        }
    }
}

@Composable
private fun LoadingState() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            Text(
                text = stringResource(R.string.price_history_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun EmptyState() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.price_history_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HistoryContent(
    history: PriceHistory,
    onEditEntry: (Expense) -> Unit,
) {
    val unitHistory = history.unitPriceHistory
    var showUnitPrice by rememberSaveable(history.name, unitHistory != null) {
        mutableStateOf(false)
    }
    val activeUnitHistory = if (showUnitPrice) unitHistory else null
    val activeStats = activeUnitHistory?.stats ?: history.stats
    val activeUnitLabel = activeUnitHistory?.priceUnitLabel
    val previousDate = if (activeUnitHistory != null) {
        activeUnitHistory.points.getOrNull(1)?.expense?.date
    } else {
        history.points.getOrNull(1)?.date
    }
    val isChartable = activeUnitHistory?.isChartable ?: history.isChartable
    val chartPoints = if (activeUnitHistory != null) {
        PriceHistoryCalculator.sampleUnitPricesForChart(activeUnitHistory.points).map {
            ChartPoint(date = it.expense.date, valuePaise = it.unitPricePaise)
        }
    } else {
        PriceHistoryCalculator.sampleForChart(history.points).map {
            ChartPoint(date = it.date, valuePaise = it.amountPaise)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("price_history_content"),
    ) {
        if (unitHistory != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = !showUnitPrice,
                    onClick = { showUnitPrice = false },
                    label = { Text(stringResource(R.string.price_mode_total)) },
                    modifier = Modifier.testTag("price_mode_total"),
                )
                FilterChip(
                    selected = showUnitPrice,
                    onClick = { showUnitPrice = true },
                    label = {
                        Text(
                            stringResource(
                                R.string.price_mode_unit,
                                unitHistory.priceUnitLabel,
                            ),
                        )
                    },
                    modifier = Modifier.testTag("price_mode_unit"),
                )
            }
        }

        LastPaidHeader(
            stats = activeStats,
            previousDate = previousDate,
            unitLabel = activeUnitLabel,
        )
        Spacer(Modifier.height(16.dp))
        StatsGrid(
            stats = activeStats,
            unitLabel = activeUnitLabel,
        )

        if (isChartable) {
            PriceTrendChart(
                points = chartPoints,
                unitLabel = activeUnitLabel,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
            )
        }

        if (history.points.size >= HISTORY_LIMIT) {
            Text(
                text = stringResource(R.string.price_history_truncated),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        if (!isChartable) {
            Text(
                text = stringResource(R.string.price_history_single),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp),
            )
        }

        Spacer(Modifier.height(16.dp))

        if (activeUnitHistory != null) {
            activeUnitHistory.points.forEachIndexed { index, unitPoint ->
                PurchaseRow(
                    expense = unitPoint.expense,
                    primaryPaise = unitPoint.unitPricePaise,
                    primaryUnitLabel = activeUnitHistory.priceUnitLabel,
                    secondaryText = Money.format(unitPoint.expense.amountPaise),
                    onEdit = { onEditEntry(unitPoint.expense) },
                )
                if (index < activeUnitHistory.points.lastIndex) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                }
            }
        } else {
            history.points.forEachIndexed { index, point ->
                val secondaryUnit = point.expense.unitPricePaise?.let { perUnit ->
                    stringResource(
                        R.string.unit_price_compact,
                        Money.format(perUnit),
                        point.expense.unitPriceLabel.orEmpty(),
                    )
                }
                PurchaseRow(
                    expense = point.expense,
                    primaryPaise = point.amountPaise,
                    primaryUnitLabel = null,
                    secondaryText = secondaryUnit,
                    onEdit = { onEditEntry(point.expense) },
                )
                if (index < history.points.lastIndex) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun formatHistoryPrice(paise: Long, unitLabel: String?): String =
    if (unitLabel != null) {
        stringResource(R.string.price_history_unit_per, Money.format(paise), unitLabel)
    } else {
        Money.format(paise)
    }

@Composable
private fun LastPaidHeader(
    stats: PriceStats,
    previousDate: LocalDate?,
    unitLabel: String?,
) {
    Text(
        text = stringResource(
            R.string.last_paid_amount,
            formatHistoryPrice(stats.latestPaise, unitLabel),
        ),
        style = MaterialTheme.typography.headlineSmall,
    )

    val previous = stats.previousPaise
    val percent = stats.changePercentTenths
    val change = stats.changePaise
    if (previous == null || percent == null || change == null || previousDate == null) return

    val previousText = formatHistoryPrice(previous, unitLabel)
    val previousDateText = DateRanges.formatDayWithYear(previousDate)
    val (text, color) = when {
        change > 0 -> stringResource(
            R.string.price_change_up,
            formatHistoryPrice(change, unitLabel),
            formatPercentTenths(percent),
            previousText,
            previousDateText,
        ) to MaterialTheme.colorScheme.error

        change < 0 -> stringResource(
            R.string.price_change_down,
            formatHistoryPrice(-change, unitLabel),
            formatPercentTenths(percent),
            previousText,
            previousDateText,
        ) to MaterialTheme.colorScheme.primary

        else -> stringResource(
            R.string.price_change_same,
            previousText,
            previousDateText,
        ) to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun StatsGrid(
    stats: PriceStats,
    unitLabel: String?,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            StatCell(
                label = stringResource(R.string.price_history_average),
                value = formatHistoryPrice(stats.averagePaise, unitLabel),
                modifier = Modifier.weight(1f),
            )
            StatCell(
                label = stringResource(R.string.price_history_low),
                value = formatHistoryPrice(stats.minPaise, unitLabel),
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            StatCell(
                label = stringResource(R.string.price_history_high),
                value = formatHistoryPrice(stats.maxPaise, unitLabel),
                modifier = Modifier.weight(1f),
            )
            StatCell(
                label = stringResource(R.string.price_history_purchases),
                value = pluralStringResource(
                    R.plurals.purchases_count,
                    stats.count,
                    stats.count,
                ),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StatCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
private fun PriceTrendChart(
    points: List<ChartPoint>,
    unitLabel: String?,
    modifier: Modifier = Modifier,
) {
    if (points.size < 2) return

    val lineColor = MaterialTheme.colorScheme.primary
    val dotColor = MaterialTheme.colorScheme.primary
    val minPaise = points.minOf { it.valuePaise }
    val maxPaise = points.maxOf { it.valuePaise }
    val oldestDate = points.first().date
    val newestDate = points.last().date
    val includeYear = oldestDate.year != newestDate.year
    val oldestLabel = if (includeYear) {
        DateRanges.formatDayWithYear(oldestDate)
    } else {
        DateRanges.formatDay(oldestDate)
    }
    val newestLabel = if (includeYear) {
        DateRanges.formatDayWithYear(newestDate)
    } else {
        DateRanges.formatDay(newestDate)
    }
    val minLabel = formatHistoryPrice(minPaise, unitLabel)
    val maxLabel = formatHistoryPrice(maxPaise, unitLabel)
    val chartDescription = stringResource(
        R.string.price_chart_description,
        oldestLabel,
        newestLabel,
        minLabel,
        maxLabel,
    )

    Column(
        modifier = modifier
            .testTag("price_trend_chart")
            .semantics(mergeDescendants = false) {
                contentDescription = chartDescription
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .height(CHART_HEIGHT)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                Text(
                    text = maxLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                Text(
                    text = minLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(CHART_HEIGHT),
            ) {
                val topPad = 8.dp.toPx()
                val bottomPad = 8.dp.toPx()
                val chartHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)
                val span = (maxPaise - minPaise).coerceAtLeast(1L)
                val stepX = if (points.size > 1) size.width / (points.size - 1) else 0f

                fun yFor(paise: Long): Float = if (maxPaise == minPaise) {
                    topPad + chartHeight / 2f
                } else {
                    topPad + chartHeight - ((paise - minPaise).toFloat() / span) * chartHeight
                }

                val path = Path()
                points.forEachIndexed { index, point ->
                    val x = index * stepX
                    val y = yFor(point.valuePaise)
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }

                drawPath(
                    path = path,
                    color = lineColor,
                    style = Stroke(
                        width = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )

                points.forEachIndexed { index, point ->
                    drawCircle(
                        color = dotColor,
                        radius = 3.dp.toPx(),
                        center = Offset(index * stepX, yFor(point.valuePaise)),
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = oldestLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                text = newestLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PurchaseRow(
    expense: Expense,
    primaryPaise: Long,
    primaryUnitLabel: String?,
    secondaryText: String?,
    onEdit: () -> Unit,
) {
    val formattedPrimary = formatHistoryPrice(primaryPaise, primaryUnitLabel)
    val description = stringResource(
        R.string.price_history_edit_description,
        expense.name,
        DateRanges.formatDayWithYear(expense.date),
        formattedPrimary,
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = description, onClick = onEdit)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = DateRanges.formatDayWithYear(expense.date),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        if (secondaryText != null) {
            Text(
                text = secondaryText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 12.dp),
            )
        }
        Text(
            text = formattedPrimary,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** Mirrors the repository cap so the truncation note can be shown. */
private const val HISTORY_LIMIT = 500
private val CHART_HEIGHT = 140.dp
