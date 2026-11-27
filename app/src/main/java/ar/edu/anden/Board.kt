package ar.edu.anden

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Route: obtiene el estado respetando el ciclo de vida y conecta los eventos. */
@Composable
fun PanelRoute(model: PanelModel) {
    val state by model.uiState.collectAsStateWithLifecycle()
    Board(
        state = state,
        onRefresh = model::refresh,
        onInspect = model::inspect,
        onCloseDetail = model::closeDetail,
        onLowBatteryOnlyChange = model::setLowBatteryOnly,
        onMarkReviewed = model::markReviewed
    )
}

/** Content: sin estado propio ni I/O. Dibuja el PanelState y emite eventos. */
@Composable
fun Board(
    state: PanelState,
    onRefresh: () -> Unit,
    onInspect: (String) -> Unit,
    onCloseDetail: () -> Unit,
    onLowBatteryOnlyChange: (Boolean) -> Unit,
    onMarkReviewed: (String) -> Unit
) {
    MaterialTheme {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "header") {
                Button(onClick = onRefresh, enabled = !state.busy && !state.loading) { Text("Actualizar flota") }
                when {
                    state.loading -> Text("Leyendo copia local…")
                    state.busy -> Text("Consultando el servidor…")
                    else -> state.notice?.let { notice ->
                        Text(
                            notice.text,
                            color = if (notice.isError) MaterialTheme.colorScheme.error else Color.Unspecified
                        )
                    }
                }
            }
            state.detail?.let { robot ->
                item(key = "detail") {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Ficha · ${robot.id}", style = MaterialTheme.typography.titleLarge,
                                    modifier = Modifier.weight(1f))
                                TextButton(onClick = onCloseDetail) { Text("Cerrar") }
                            }
                            Text("${robot.sector} · Batería ${robot.battery}%")
                            if (robot.reviewed) {
                                Text("✓ Revisada", style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary)
                            } else {
                                Button(onClick = { onMarkReviewed(robot.id) }) { Text("Marcar como revisada") }
                            }
                        }
                    }
                }
            }
            item(key = "filter") {
                Row(
                    Modifier.fillMaxWidth().toggleable(
                        value = state.lowBatteryOnly,
                        role = Role.Switch,
                        onValueChange = onLowBatteryOnlyChange
                    ),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Solo batería baja (menos de $LOW_BATTERY_THRESHOLD %)", modifier = Modifier.weight(1f))
                    Switch(checked = state.lowBatteryOnly, onCheckedChange = null)
                }
            }
            if (!state.loading) {
                item(key = "count") {
                    val count = if (state.lowBatteryOnly) {
                        "Batería baja (${state.visible.size} de ${state.rows.size})"
                    } else {
                        "Unidades (${state.visible.size})"
                    }
                    Text(count, style = MaterialTheme.typography.titleMedium)
                }
                if (state.visible.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            if (state.rows.isEmpty()) "La ronda vigente no tiene unidades."
                            else "Ninguna unidad con batería baja en la ronda vigente."
                        )
                    }
                }
                items(state.visible, key = { it.id }) { robot ->
                    OutlinedButton(onClick = { onInspect(robot.id) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${robot.id} · ${robot.sector} · ${robot.battery}%" + if (robot.reviewed) " · ✓" else "")
                    }
                }
            }
        }
    }
}
