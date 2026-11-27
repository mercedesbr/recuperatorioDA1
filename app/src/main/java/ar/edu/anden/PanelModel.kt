package ar.edu.anden

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Aviso para el operador. isError permite destacarlo (además del texto). */
data class Notice(val text: String, val isError: Boolean = false)

data class PanelState(
    /** Ronda vigente completa: de acá sale la ficha (filtrar no la afecta). */
    val rows: List<FleetItem> = emptyList(),
    /** Lo que se lista: la ronda completa o solo batería baja (filtrado en SQL). */
    val visible: List<FleetItem> = emptyList(),
    /** Filtro "Solo batería baja". */
    val lowBatteryOnly: Boolean = false,
    /** Identidad de la unidad seleccionada, no una copia de sus datos. */
    val selectedId: String? = null,
    /** Primera lectura de la copia local en curso. */
    val loading: Boolean = true,
    /** Actualización remota en curso. */
    val busy: Boolean = false,
    val notice: Notice? = null
) {
    /** La ficha se deriva de la ronda vigente: si la unidad ya no está, no hay ficha. */
    val detail: FleetItem? get() = selectedId?.let { id -> rows.firstOrNull { it.id == id } }
}

class PanelModel(
    private val repo: FleetRepository,
    private val saved: SavedStateHandle
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        PanelState(
            selectedId = saved[KEY_SELECTED],
            lowBatteryOnly = saved[KEY_LOW_BATTERY] ?: false
        )
    )
    val uiState: StateFlow<PanelState> = _uiState.asStateFlow()

    /** Serializa "leer la copia local y publicarla" para que dos lecturas no se pisen. */
    private val reloadMutex = Mutex()

    init { loadLocal() }

    fun inspect(id: String) = select(id)

    fun closeDetail() = select(null)

    /** Consigna 3: persiste la marca (idempotente) y relee para mostrarla en ficha y lista. */
    fun markReviewed(id: String) {
        viewModelScope.launch {
            try {
                val isNew = repo.markReviewed(id)
                reload()
                val text = if (isNew) "$id marcada como revisada." else "$id ya estaba marcada como revisada."
                _uiState.update { it.copy(notice = Notice(text)) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _uiState.update { it.copy(notice = Notice("No se pudo guardar la marca de $id. Podés reintentar.", isError = true)) }
            }
        }
    }

    fun setLowBatteryOnly(enabled: Boolean) {
        saved[KEY_LOW_BATTERY] = enabled
        _uiState.update { it.copy(lowBatteryOnly = enabled) }
        viewModelScope.launch {
            try {
                reload()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _uiState.update { it.copy(notice = Notice("No se pudo leer la copia local.", isError = true)) }
            }
        }
    }

    fun refresh() {
        val current = _uiState.value
        if (current.busy || current.loading) return
        _uiState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val outcome = repo.refresh()
                // Solo una ronda aceptada cambia la copia local; en otro caso se conserva la vigente.
                val closed = if (outcome is RefreshOutcome.Accepted) reload() else null
                val closedNote = closed?.let { " La ficha de $it se cerró: no está en la ronda." } ?: ""
                _uiState.update { it.copy(notice = outcome.toNotice(closedNote)) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _uiState.update { it.copy(notice = Notice("No se pudo leer la copia local. Podés reintentar.", isError = true)) }
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }

    private fun loadLocal() {
        viewModelScope.launch {
            try {
                reload()
                _uiState.update { it.copy(notice = Notice("Copia local")) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _uiState.update { it.copy(notice = Notice("No se pudo leer la copia local.", isError = true)) }
            } finally {
                _uiState.update { it.copy(loading = false) }
            }
        }
    }

    /**
     * Relee la copia local con el filtro vigente y publica ronda + lista.
     * Si la unidad seleccionada ya no está en la ronda, cierra la ficha y devuelve su id.
     */
    private suspend fun reload(): String? = reloadMutex.withLock {
        val snapshot = repo.snapshot(_uiState.value.lowBatteryOnly)
        val previous = _uiState.value.selectedId
        val kept = previous?.takeIf { id -> snapshot.all.any { it.id == id } }
        if (kept != previous) saved[KEY_SELECTED] = kept
        _uiState.update { it.copy(rows = snapshot.all, visible = snapshot.visible, selectedId = kept) }
        if (previous != null && kept == null) previous else null
    }

    private fun select(id: String?) {
        saved[KEY_SELECTED] = id
        _uiState.update { it.copy(selectedId = id) }
    }

    private fun RefreshOutcome.toNotice(extra: String): Notice = when (this) {
        is RefreshOutcome.Accepted ->
            Notice((if (count == 0) "Ronda recibida: sin unidades." else "Ronda recibida: $count unidades.") + extra)
        is RefreshOutcome.Rejected ->
            Notice("Ronda rechazada: $reason. Se conserva la última copia válida.", isError = true)
        RefreshOutcome.NoConnection ->
            Notice("Sin conexión con el servidor. Se muestra la última copia guardada.", isError = true)
        is RefreshOutcome.HttpError ->
            Notice("El servidor respondió con error HTTP $code. Se conserva la última copia.", isError = true)
        RefreshOutcome.BadFormat ->
            Notice("La respuesta del servidor no tiene el formato esperado. Se conserva la última copia.", isError = true)
    }

    companion object {
        private const val KEY_SELECTED = "selectedId"
        private const val KEY_LOW_BATTERY = "lowBatteryOnly"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as AndenApp
                PanelModel(app.container.fleetRepository, createSavedStateHandle())
            }
        }
    }
}
