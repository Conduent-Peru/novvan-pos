package com.novvan.pos.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.novvan.pos.ui.theme.PosTypeScale

/**
 * Acción de confirmación reutilizable. Sólo presenta el importe ya calculado;
 * validar permisos, límites y ejecutar el cobro corresponde al flujo que la utiliza.
 */
@Composable
fun AmountConfirmationButton(formattedAmount: String, actionDescription: String, enabled: Boolean, onConfirm: () -> Unit) {
    TextButton(onClick = onConfirm, enabled = enabled,
        modifier = Modifier.semantics { contentDescription = actionDescription }) {
        Text(formattedAmount,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = PosTypeScale.confirmationAmountSize,
                lineHeight = PosTypeScale.confirmationAmountLineHeight,
                fontWeight = FontWeight.Bold,
            ))
    }
}
