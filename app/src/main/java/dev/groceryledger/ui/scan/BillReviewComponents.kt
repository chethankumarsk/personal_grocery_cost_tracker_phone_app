package dev.groceryledger.ui.scan

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.groceryledger.R
import dev.groceryledger.domain.date.DateRanges
import dev.groceryledger.domain.model.Categories
import dev.groceryledger.domain.model.Quantities
import dev.groceryledger.domain.model.QuantityUnit
import dev.groceryledger.domain.model.UnitPrices
import dev.groceryledger.domain.money.Money
import dev.groceryledger.domain.money.MoneyParseResult
import dev.groceryledger.domain.scan.BillDateStatus
import dev.groceryledger.domain.scan.BillScanNormalizer
import dev.groceryledger.ui.ReviewedBill
import dev.groceryledger.ui.ReviewedBillItem
import java.time.LocalDate

private val AmberContainerLight = Color(0xFFFFF3CD)
private val AmberContentLight = Color(0xFF7A4F01)
private val AmberContainerDark = Color(0xFF4A3600)
private val AmberContentDark = Color(0xFFFFDF8E)

@Composable
internal fun rememberAmberColors(): Pair<Color, Color> {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) {
        AmberContainerDark to AmberContentDark
    } else {
        AmberContainerLight to AmberContentLight
    }
}

@Composable
internal fun AmberBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    val (container, content) = rememberAmberColors()
    Surface(
        modifier = modifier,
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(8.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewedBillCard(
    bill: ReviewedBill,
    billIndex: Int,
    isSaving: Boolean,
    onPickDate: () -> Unit,
    onSetAllSelected: (selected: Boolean) -> Unit,
    onOpenBulkCategory: () -> Unit,
    onToggleItem: (itemId: Long) -> Unit,
    onEditItem: (item: ReviewedBillItem) -> Unit,
    onRemoveItem: (itemId: Long) -> Unit,
    onAddItem: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val storeTitle = bill.storeName.ifBlank {
        stringResource(R.string.scan_bill_default_store, billIndex + 1)
    }
    val billSelectedTotalPaise = bill.items
        .filter { it.isSelected }
        .sumOf { it.amountPaise }
    val isLargeFont = LocalDensity.current.fontScale >= 1.5f

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("scan_bill_card_${bill.id}"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = storeTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedButton(
                onClick = onPickDate,
                enabled = !isSaving,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("scan_bill_date_${bill.id}"),
            ) {
                Icon(
                    imageVector = Icons.Default.DateRange,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                if (isLargeFont) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = DateRanges.formatEditableDate(bill.date),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = stringResource(R.string.change_date),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                } else {
                    Text(
                        text = DateRanges.formatEditableDate(bill.date),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.change_date),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            when (bill.dateStatus) {
                BillDateStatus.DEFAULTED_TODAY -> AmberBadge(
                    text = stringResource(R.string.scan_date_defaulted),
                    modifier = Modifier.testTag("scan_date_badge_${bill.id}"),
                )
                BillDateStatus.CLAMPED_FUTURE -> AmberBadge(
                    text = stringResource(R.string.scan_date_clamped),
                    modifier = Modifier.testTag("scan_date_badge_${bill.id}"),
                )
                BillDateStatus.EXTRACTED -> Unit
            }

            if (bill.ignoredFeesNote.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(16.dp),
                    )
                    Text(
                        text = stringResource(R.string.scan_fees_ignored, bill.ignoredFeesNote),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            BillTotalsSummary(
                selectedTotalPaise = billSelectedTotalPaise,
                printedTotalPaise = bill.printedTotalPaise,
                isLargeFont = isLargeFont,
            )

            if (bill.items.isNotEmpty()) {
                val allSelected = bill.items.all { it.isSelected }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(
                        onClick = { onSetAllSelected(!allSelected) },
                        enabled = !isSaving,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("scan_select_all_${bill.id}"),
                    ) {
                        Text(
                            stringResource(
                                if (allSelected) {
                                    R.string.scan_unselect_all
                                } else {
                                    R.string.scan_select_all
                                },
                            ),
                        )
                    }
                    TextButton(
                        onClick = onOpenBulkCategory,
                        enabled = !isSaving,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("scan_bulk_category_${bill.id}"),
                    ) {
                        Text(stringResource(R.string.scan_set_category))
                    }
                }
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            )

            bill.items.forEachIndexed { index, item ->
                ReviewedBillItemRow(
                    item = item,
                    isSaving = isSaving,
                    isLargeFont = isLargeFont,
                    onToggle = { onToggleItem(item.id) },
                    onEdit = { onEditItem(item) },
                    onRemove = { onRemoveItem(item.id) },
                )
                if (index < bill.items.lastIndex) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )
                }
            }

            TextButton(
                onClick = onAddItem,
                enabled = !isSaving,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("scan_add_item_${bill.id}"),
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.scan_add_item))
            }
        }
    }
}

@Composable
private fun BillTotalsSummary(
    selectedTotalPaise: Long,
    printedTotalPaise: Long?,
    isLargeFont: Boolean,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (isLargeFont || printedTotalPaise == null) {
            Text(
                text = stringResource(R.string.scan_selected_total, Money.format(selectedTotalPaise)),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            if (printedTotalPaise != null) {
                Text(
                    text = stringResource(R.string.scan_printed_total, Money.format(printedTotalPaise)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.scan_selected_total, Money.format(selectedTotalPaise)),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.scan_printed_total, Money.format(printedTotalPaise)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (printedTotalPaise != null && selectedTotalPaise != printedTotalPaise) {
            val (_, amberContent) = rememberAmberColors()
            Text(
                text = stringResource(
                    R.string.scan_total_mismatch,
                    Money.format(printedTotalPaise),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = amberContent,
            )
        }
    }
}

@Composable
private fun ReviewedBillItemRow(
    item: ReviewedBillItem,
    isSaving: Boolean,
    isLargeFont: Boolean,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val metadata = buildItemMetadata(item)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = item.isSelected,
            onCheckedChange = { onToggle() },
            enabled = !isSaving,
            modifier = Modifier.testTag("scan_item_checkbox_${item.id}"),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clickable(enabled = !isSaving, onClick = onEdit)
                .padding(horizontal = 4.dp, vertical = 6.dp)
                .testTag("scan_item_row_${item.id}"),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge,
                color = if (item.isSelected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            if (isLargeFont) {
                Text(
                    text = Money.format(item.amountPaise),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (item.isSelected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            if (metadata.isNotEmpty()) {
                Text(
                    text = metadata,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!item.matchedAliasFrom.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.scan_alias_matched, item.matchedAliasFrom),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("scan_alias_caption_${item.id}"),
                )
            }
            if (item.isPossibleDuplicate) {
                Spacer(Modifier.height(4.dp))
                AmberBadge(
                    text = stringResource(R.string.scan_possible_duplicate),
                    modifier = Modifier.testTag("scan_duplicate_badge_${item.id}"),
                )
            }
        }

        if (!isLargeFont) {
            Text(
                text = Money.format(item.amountPaise),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (item.isSelected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(start = 4.dp),
            )
        }

        IconButton(
            onClick = onRemove,
            enabled = !isSaving,
            modifier = Modifier.testTag("scan_item_remove_${item.id}"),
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = stringResource(R.string.scan_remove_item, item.name),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun buildItemMetadata(item: ReviewedBillItem): String {
    val parts = mutableListOf<String>()
    if (item.category.isNotBlank() && item.category != Categories.UNCATEGORIZED) {
        parts += item.category
    }
    val unit = QuantityUnit.fromId(item.unit)
    val quantityMilli = item.quantityMilli
    if (unit != null && quantityMilli != null && quantityMilli > 0L) {
        val unitLabel = stringResource(unit.scanLabelRes())
        parts += "${Quantities.format(quantityMilli)} $unitLabel"
        UnitPrices.perBaseUnitPaise(item.amountPaise, quantityMilli, unit)?.let { perUnit ->
            parts += stringResource(
                R.string.unit_price_compact,
                Money.format(perUnit),
                UnitPrices.priceUnitLabel(unit),
            )
        }
    }
    return parts.joinToString(" · ")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BillDatePickerDialog(
    initialDate: LocalDate,
    today: LocalDate,
    onDateSelected: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val safeInitialDate = initialDate.takeUnless { it.isAfter(today) } ?: today
    val datePickerState = rememberDatePickerState(
        initialSelectedDateMillis = DateRanges.toUtcMillis(safeInitialDate),
        selectableDates = remember(today) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                    !DateRanges.fromUtcMillis(utcTimeMillis).isAfter(today)

                override fun isSelectableYear(year: Int): Boolean = year <= today.year
            }
        },
    )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    datePickerState.selectedDateMillis?.let { millis ->
                        val picked = DateRanges.fromUtcMillis(millis)
                        if (!picked.isAfter(today)) {
                            onDateSelected(picked)
                        }
                    }
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    ) {
        DatePicker(state = datePickerState)
    }
}

private enum class ScanNameError {
    REQUIRED,
    TOO_LONG,
}

private enum class ScanAmountError {
    REQUIRED,
    INVALID,
    TOO_LARGE,
}

@Composable
internal fun BillItemEditDialog(
    billId: Long,
    existingItem: ReviewedBillItem?,
    categories: List<String>,
    onConfirm: (name: String, amountPaise: Long, quantityMilli: Long?, unit: String?, category: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val stateKey = "${billId}_${existingItem?.id ?: "new"}"
    var name by rememberSaveable(stateKey) { mutableStateOf(existingItem?.name.orEmpty()) }
    var amountText by rememberSaveable(stateKey) {
        mutableStateOf(existingItem?.let { Money.formatEditable(it.amountPaise) }.orEmpty())
    }
    var quantityText by rememberSaveable(stateKey) {
        mutableStateOf(existingItem?.quantityMilli?.let(Quantities::format).orEmpty())
    }
    var selectedUnitId by rememberSaveable(stateKey) {
        mutableStateOf(existingItem?.unit)
    }
    var selectedCategory by rememberSaveable(stateKey) {
        mutableStateOf(existingItem?.category ?: Categories.UNCATEGORIZED)
    }
    var nameError by rememberSaveable(stateKey) { mutableStateOf<ScanNameError?>(null) }
    var amountError by rememberSaveable(stateKey) { mutableStateOf<ScanAmountError?>(null) }
    var quantityError by rememberSaveable(stateKey) { mutableStateOf(false) }

    val allCategories = remember(categories, existingItem?.category) {
        buildList {
            add(Categories.UNCATEGORIZED)
            categories.filter { it != Categories.UNCATEGORIZED }.forEach(::add)
            val existingCat = existingItem?.category
            if (!existingCat.isNullOrBlank() && existingCat != Categories.UNCATEGORIZED) {
                add(existingCat)
            }
        }.distinct()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        // Avoid infinite layout loops in Compose BOM 2025.05.01 + Robolectric when
        // AlertDialog contains OutlinedTextField instances.
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 24.dp)
            .widthIn(max = 560.dp),
        title = {
            Text(
                stringResource(
                    if (existingItem == null) R.string.scan_add_item else R.string.scan_edit_item,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { value ->
                        name = value.take(BillScanNormalizer.MAX_ITEM_NAME_LENGTH + 1)
                        nameError = null
                    },
                    label = { Text(stringResource(R.string.item_name)) },
                    placeholder = { Text(stringResource(R.string.item_name_hint)) },
                    singleLine = true,
                    isError = nameError != null,
                    supportingText = nameError?.let { error ->
                        {
                            Text(
                                stringResource(
                                    when (error) {
                                        ScanNameError.REQUIRED -> R.string.error_name_required
                                        ScanNameError.TOO_LONG -> R.string.error_name_too_long
                                    },
                                ),
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("scan_item_name"),
                )

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { value ->
                        amountText = value
                            .filter { it.isDigit() || it == '.' }
                            .take(12)
                        amountError = null
                    },
                    label = { Text(stringResource(R.string.amount)) },
                    placeholder = { Text(stringResource(R.string.amount_hint)) },
                    prefix = { Text(stringResource(R.string.currency_symbol)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = amountError != null,
                    supportingText = amountError?.let { error ->
                        {
                            Text(
                                stringResource(
                                    when (error) {
                                        ScanAmountError.REQUIRED -> R.string.error_amount_required
                                        ScanAmountError.INVALID -> R.string.error_amount_invalid
                                        ScanAmountError.TOO_LARGE -> R.string.error_amount_too_large
                                    },
                                ),
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("scan_item_amount"),
                )

                OutlinedTextField(
                    value = quantityText,
                    onValueChange = { value ->
                        quantityText = value
                            .filter { it.isDigit() || it == '.' }
                            .take(12)
                        quantityError = false
                        if (quantityText.isNotBlank() && selectedUnitId == null) {
                            selectedUnitId = QuantityUnit.PIECE.id
                        }
                    },
                    label = { Text(stringResource(R.string.quantity)) },
                    placeholder = { Text(stringResource(R.string.quantity_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = quantityError,
                    supportingText = if (quantityError) {
                        { Text(stringResource(R.string.error_quantity_invalid)) }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("scan_item_quantity"),
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QuantityUnit.entries.forEach { unit ->
                        FilterChip(
                            selected = selectedUnitId == unit.id,
                            onClick = {
                                selectedUnitId = if (selectedUnitId == unit.id && quantityText.isBlank()) {
                                    null
                                } else {
                                    unit.id
                                }
                            },
                            label = { Text(stringResource(unit.scanLabelRes())) },
                            modifier = Modifier.testTag("scan_item_unit_${unit.id}"),
                        )
                    }
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.category),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        allCategories.forEach { category ->
                            FilterChip(
                                selected = selectedCategory == category,
                                onClick = { selectedCategory = category },
                                label = {
                                    Text(
                                        if (category == Categories.UNCATEGORIZED) {
                                            stringResource(R.string.category_uncategorized)
                                        } else {
                                            category
                                        },
                                    )
                                },
                                modifier = Modifier.testTag("scan_item_category_$category"),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmedName = name.trim()
                    val nextNameError = when {
                        trimmedName.isEmpty() -> ScanNameError.REQUIRED
                        trimmedName.length > BillScanNormalizer.MAX_ITEM_NAME_LENGTH ->
                            ScanNameError.TOO_LONG
                        else -> null
                    }
                    val parsedAmount = Money.parse(amountText)
                    val nextAmountError = when (parsedAmount) {
                        MoneyParseResult.Empty -> ScanAmountError.REQUIRED
                        MoneyParseResult.Invalid -> ScanAmountError.INVALID
                        MoneyParseResult.TooLarge -> ScanAmountError.TOO_LARGE
                        is MoneyParseResult.Valid -> null
                    }
                    val trimmedQty = quantityText.trim()
                    val parsedQty = if (trimmedQty.isEmpty()) null else Quantities.parse(trimmedQty)
                    val nextQtyError = trimmedQty.isNotEmpty() && parsedQty == null

                    nameError = nextNameError
                    amountError = nextAmountError
                    quantityError = nextQtyError

                    if (nextNameError == null &&
                        parsedAmount is MoneyParseResult.Valid &&
                        !nextQtyError
                    ) {
                        val finalUnit = if (parsedQty != null) {
                            QuantityUnit.fromId(selectedUnitId)?.id ?: QuantityUnit.PIECE.id
                        } else {
                            null
                        }
                        onConfirm(
                            trimmedName,
                            parsedAmount.paise,
                            parsedQty,
                            finalUnit,
                            selectedCategory,
                        )
                    }
                },
                modifier = Modifier.testTag("scan_item_dialog_save"),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("scan_item_dialog_cancel"),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BulkCategoryPickerDialog(
    categories: List<String>,
    onSelectCategory: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val allCategories = remember(categories) {
        buildList {
            add(Categories.UNCATEGORIZED)
            categories.filter { it != Categories.UNCATEGORIZED }.forEach(::add)
        }.distinct()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 24.dp)
            .widthIn(max = 560.dp),
        title = { Text(stringResource(R.string.scan_bulk_category_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.scan_bulk_category_selected_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    allCategories.forEach { category ->
                        FilterChip(
                            selected = false,
                            onClick = { onSelectCategory(category) },
                            label = {
                                Text(
                                    if (category == Categories.UNCATEGORIZED) {
                                        stringResource(R.string.category_uncategorized)
                                    } else {
                                        category
                                    },
                                )
                            },
                            modifier = Modifier.testTag("scan_bulk_category_chip_$category"),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("scan_bulk_category_cancel"),
            ) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

internal fun QuantityUnit.scanLabelRes(): Int = when (this) {
    QuantityUnit.KILOGRAM -> R.string.unit_kg
    QuantityUnit.GRAM -> R.string.unit_g
    QuantityUnit.LITRE -> R.string.unit_litre
    QuantityUnit.MILLILITRE -> R.string.unit_ml
    QuantityUnit.PIECE -> R.string.unit_piece
}
