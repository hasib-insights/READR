package com.readr.app.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.readr.app.di.AppContainer
import com.readr.app.domain.model.ReadrDocument
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    /** The bookshelf, most recently opened first. */
    val documents: List<ReadrDocument> = emptyList(),
    val loading: Boolean = true,
)

/**
 * Minimal home screen state: the bookshelf and the document picker — nothing
 * else. Search, filters, view modes and favorites were removed in 1.1.0 to
 * keep READR a shelf you open books from.
 */
class HomeViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.documentRepository

    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val uiState: StateFlow<HomeUiState> = repo.observeAll()
        .map { docs ->
            HomeUiState(
                documents = docs.sortedWith(
                    compareByDescending<ReadrDocument> { it.lastOpenedAt ?: 0L }
                        .thenByDescending { it.addedAt }
                ),
                loading = false,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())

    /** Opens documents in place through SAF; nothing is copied or uploaded. */
    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _importing.value = true
            val outcome = container.importer.import(uris)
            _importing.value = false
            _message.value = when {
                outcome.failures.isNotEmpty() && outcome.importedCount == 0 ->
                    outcome.failures.first()
                outcome.failures.isNotEmpty() ->
                    "Opened ${outcome.importedCount}, ${outcome.failures.size} failed: ${outcome.failures.first()}"
                else ->
                    "Added ${outcome.importedCount} document${if (outcome.importedCount == 1) "" else "s"}"
            }
        }
    }

    fun remove(id: Long) {
        viewModelScope.launch { repo.remove(id) }
    }

    fun consumeMessage() {
        _message.value = null
    }
}
