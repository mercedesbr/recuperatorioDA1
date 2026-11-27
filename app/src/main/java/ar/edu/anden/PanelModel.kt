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

/** Aviso para el operador. isError permite destacarlo (además del texto). */
data class Notice(val text: String, val isError: Boolean = false)

data class PanelState(
    /** Ronda vigente completa (fuente: la copia local del Repository). */
    val rows: List<Robot> = emptyList(),
    /** Identidad de la unidad seleccionada, no una copia de sus datos. */
    val selectedId: String? = null,
    /** Primera lectura de la copia local en curso. */
    val loading: Boolean = true,
    /** Actualización remota en curso. */
    val busy: Boolean = false,
    val notice: Notice? = null
) {
    /** La ficha se deriva de la ronda vigente: si la unidad ya no está, no hay ficha. */
    val detail: Robot? get() = selectedId?.let { id -> rows.firstOrNull { it.id == id } }
}

class PanelModel(
    private val repo: FleetRepository,
    private val saved: SavedStateHandle
) : ViewModel() {
    private val _uiState = MutableStateFlow(PanelState(selectedId = saved[KEY_SELECTED]))
    val uiState: StateFlow<PanelState> = _uiState.asStateFlow()

    init { loadLocal() }

    fun inspect(id: String) = select(id)

    fun closeDetail() = select(null)

    fun refresh() {
        val current = _uiState.value
        if (current.busy || current.loading) return
        _uiState.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val outcome = repo.refresh()
                // Solo una ronda aceptada cambia la copia local; en otro caso se conserva la vigente.
                val rows = if (outcome is RefreshOutcome.Accepted) repo.local() else _uiState.value.rows
                val previous = _uiState.value.selectedId
                val kept = previous?.takeIf { id -> rows.any { it.id == id } }
                if (kept != previous) saved[KEY_SELECTED] = kept
                val closedNote = if (previous != null && kept == null) " La ficha de $previous se cerró: no está en la ronda." else ""
                _uiState.update {
                    it.copy(rows = rows, selectedId = kept, notice = outcome.toNotice(closedNote))
                }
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
                val rows = repo.local()
                val selected = _uiState.value.selectedId?.takeIf { id -> rows.any { it.id == id } }
                saved[KEY_SELECTED] = selected
                _uiState.update { it.copy(rows = rows, selectedId = selected, notice = Notice("Copia local")) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _uiState.update { it.copy(notice = Notice("No se pudo leer la copia local.", isError = true)) }
            } finally {
                _uiState.update { it.copy(loading = false) }
            }
        }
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

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as AndenApp
                PanelModel(app.container.fleetRepository, createSavedStateHandle())
            }
        }
    }
}
