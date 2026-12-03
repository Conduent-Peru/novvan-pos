package com.novvan.pos.feature.login

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.novvan.pos.ui.components.PosActionButton

@Composable
fun RecoveryScreen(state: SessionUiState, onRecover: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Text("Verificar servicio", style = MaterialTheme.typography.headlineMedium)
        Text("Se conserva la información del servicio para evitar una apertura o un cierre duplicado.")
        state.session.service?.let {
            Text("Operador ${it.agentCode} · Emplazamiento ${it.siteCode}")
            it.serviceNumber?.let { number -> Text("Servicio N.º $number") }
        }
        PosActionButton(if (state.busy) "Verificando servicio…" else "Verificar estado del servicio",
            onRecover, enabled = !state.busy, busy = state.busy)
    }
}
