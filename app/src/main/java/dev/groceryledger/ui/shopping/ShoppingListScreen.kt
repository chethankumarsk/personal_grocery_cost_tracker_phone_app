package dev.groceryledger.ui.shopping

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import dev.groceryledger.R
import dev.groceryledger.domain.model.ItemSuggestion
import dev.groceryledger.domain.model.ShoppingItem
import dev.groceryledger.domain.money.Money
import dev.groceryledger.domain.money.MoneyParseResult

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShoppingListScreen(
    items: List<ShoppingItem>,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onAdd: (String, String) -> Unit,
    onToggle: (ShoppingItem) -> Unit,
    onDelete: (Long) -> Unit,
    onAddChecked: () -> Unit,
    onClear: () -> Unit,
    suggestions: List<ItemSuggestion> = emptyList(),
    onQueryChange: (String) -> Unit = {},
    onUpdateItem: (id: Long, name: String, amountText: String) -> Unit = { _, _, _ -> },
) {
    var name by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var editingItemId by rememberSaveable { mutableStateOf<Long?>(null) }
    var editName by rememberSaveable { mutableStateOf("") }
    var editAmount by rememberSaveable { mutableStateOf("") }
    var editAmountInvalid by rememberSaveable { mutableStateOf(false) }
    var showClearDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(items, editingItemId) {
        if (editingItemId != null && items.none { it.id == editingItemId }) {
            editingItemId = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.shopping_list)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            val largeText = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE
            val handleNameChange: (String) -> Unit = { updated ->
                name = updated
                onQueryChange(updated)
            }
            if (largeText) {
                // The fixed-width amount field cannot fit its label at 200% font, so stack.
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ItemNameField(
                        value = name,
                        onValueChange = handleNameChange,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    AmountField(
                        value = amount,
                        onValueChange = { amount = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ItemNameField(
                        value = name,
                        onValueChange = handleNameChange,
                        modifier = Modifier.weight(1f),
                    )
                    AmountField(
                        value = amount,
                        onValueChange = { amount = it },
                        modifier = Modifier.width(132.dp),
                    )
                }
            }

            if (name.trim().length >= 2 && suggestions.isNotEmpty()) {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Text(
                        text = stringResource(R.string.shopping_suggestions),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        suggestions.forEach { suggestion ->
                            AssistChip(
                                onClick = {
                                    name = suggestion.name.take(MAX_NAME_LENGTH)
                                    amount = Money.formatEditable(suggestion.lastPricePaise)
                                    onQueryChange("")
                                },
                                label = {
                                    Text(
                                        text = "${suggestion.name} · ${Money.format(suggestion.lastPricePaise)}",
                                        maxLines = 1,
                                    )
                                },
                            )
                        }
                    }
                }
            }

            Button(
                onClick = {
                    onAdd(name, amount)
                    name = ""
                    amount = ""
                    onQueryChange("")
                },
                enabled = name.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) {
                Text(stringResource(R.string.shopping_add))
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))

            if (items.isEmpty()) {
                Text(
                    text = stringResource(R.string.shopping_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                items.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = item.isChecked,
                            onCheckedChange = { onToggle(item) },
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(MaterialTheme.shapes.small)
                                .clickable(
                                    onClickLabel = stringResource(
                                        R.string.shopping_tap_to_edit,
                                        item.name,
                                    ),
                                    onClick = {
                                        editingItemId = item.id
                                        editName = item.name
                                        editAmount = item.amountPaise
                                            ?.let(Money::formatEditable)
                                            .orEmpty()
                                        editAmountInvalid = false
                                    },
                                )
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = item.name,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = item.amountPaise?.let(Money::format)
                                    ?: stringResource(R.string.shopping_tap_to_add_price),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onDelete(item.id) }) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = stringResource(
                                    R.string.shopping_delete_item,
                                    item.name,
                                ),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp))

            val checkedPriced = items.filter { it.isChecked && (it.amountPaise ?: 0L) > 0L }
            val checkedPricedTotal = checkedPriced.sumOf { it.amountPaise ?: 0L }

            Button(
                onClick = onAddChecked,
                enabled = items.any { it.isChecked },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shopping_add_checked"),
            ) {
                Text(
                    if (checkedPriced.isNotEmpty()) {
                        pluralStringResource(
                            R.plurals.shopping_add_checked_with_total,
                            checkedPriced.size,
                            checkedPriced.size,
                            Money.format(checkedPricedTotal),
                        )
                    } else {
                        stringResource(R.string.shopping_add_checked)
                    },
                )
            }
            Text(
                text = stringResource(R.string.shopping_add_checked_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            if (items.isNotEmpty()) {
                TextButton(
                    onClick = { showClearDialog = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                ) {
                    Text(stringResource(R.string.shopping_clear))
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    editingItemId?.let { id ->
        items.firstOrNull { it.id == id }?.let { editingItem ->
            EditShoppingItemDialog(
                name = editName,
                amount = editAmount,
                amountInvalid = editAmountInvalid,
                onNameChange = { editName = it.take(MAX_NAME_LENGTH) },
                onAmountChange = { raw ->
                    editAmount = raw.filter { it.isDigit() || it == '.' }.take(12)
                    editAmountInvalid = false
                },
                onSave = {
                    val amountValid = editAmount.isBlank() ||
                        Money.parse(editAmount) is MoneyParseResult.Valid
                    if (!amountValid) {
                        editAmountInvalid = true
                    } else {
                        onUpdateItem(editingItem.id, editName, editAmount)
                        editingItemId = null
                    }
                },
                onDismiss = { editingItemId = null },
            )
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text(stringResource(R.string.shopping_clear_title)) },
            text = { Text(stringResource(R.string.shopping_clear_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        onClear()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text(stringResource(R.string.shopping_clear_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun EditShoppingItemDialog(
    name: String,
    amount: String,
    amountInvalid: Boolean,
    onNameChange: (String) -> Unit,
    onAmountChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 24.dp)
            .widthIn(max = 560.dp),
        title = { Text(stringResource(R.string.shopping_edit_item)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onNameChange,
                    label = { Text(stringResource(R.string.shopping_item_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amount,
                    onValueChange = onAmountChange,
                    label = { Text(stringResource(R.string.shopping_amount)) },
                    prefix = { Text(stringResource(R.string.currency_symbol)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = amountInvalid,
                    supportingText = if (amountInvalid) {
                        { Text(stringResource(R.string.shopping_invalid_amount)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onSave,
                enabled = name.isNotBlank(),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun ItemNameField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.take(MAX_NAME_LENGTH)) },
        label = { Text(stringResource(R.string.shopping_item_name)) },
        singleLine = true,
        modifier = modifier.testTag("shopping_item_name"),
    )
}

@Composable
private fun AmountField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { raw ->
            onValueChange(raw.filter { it.isDigit() || it == '.' }.take(12))
        },
        label = { Text(stringResource(R.string.shopping_amount)) },
        prefix = { Text(stringResource(R.string.currency_symbol)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier.testTag("shopping_amount"),
    )
}

/** Font scale at which the side-by-side item/amount row no longer fits. */
private const val LARGE_TEXT_SCALE = 1.5f
private const val MAX_NAME_LENGTH = 80
