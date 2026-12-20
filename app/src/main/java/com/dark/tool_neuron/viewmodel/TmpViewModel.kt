package com.dark.tool_neuron.viewmodel

import androidx.lifecycle.ViewModel
import com.dark.tool_neuron.tmp.PinMode
import com.dark.tool_neuron.tmp.TmpPartition
import com.dark.tool_neuron.tmp.TmpRuntime
import com.dark.tool_neuron.tmp.TmpUiState
import com.dark.tool_neuron.model.ModelInfo
import com.dark.tool_neuron.repo.ModelRepository
import com.dark.tool_neuron.tmp.WriteMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

@HiltViewModel
class TmpViewModel @Inject constructor(
    runtime: TmpRuntime,
    modelRepo: ModelRepository,
) : ViewModel() {

    private val session = runtime.session

    private val _state = MutableStateFlow(session.state)
    val state: StateFlow<TmpUiState> = _state.asStateFlow()

    val models: StateFlow<List<ModelInfo>> = modelRepo.models

    fun create(password: String) {
        _state.value = session.create(password.toCharArray())
    }

    fun unlock(password: String) {
        _state.value = session.unlock(password.toCharArray())
    }

    fun lock() {
        _state.value = session.lock()
    }

    fun savePersona(text: String) {
        _state.value = session.writePersona(text)
    }

    fun select(partition: TmpPartition, modelId: String?) {
        _state.value = session.select(partition, modelId)
    }

    fun open(path: String) {
        _state.value = session.open(path)
    }

    fun edit(text: String) {
        _state.value = session.edit(text)
    }

    fun save(mode: WriteMode = WriteMode.REPLACE) {
        _state.value = session.save(mode)
    }

    fun newFile(name: String) {
        _state.value = session.newFile(name)
    }

    fun pin(path: String, mode: PinMode) {
        _state.value = session.pin(path, mode)
    }

    fun trash(path: String) {
        _state.value = session.trash(path)
    }

    fun copyToModel(path: String, modelId: String) {
        _state.value = session.copyToModel(path, modelId)
    }

    fun selectModel(modelId: String?) {
        _state.value = session.setModel(modelId)
    }

    fun search(query: String) {
        _state.value = session.search(query)
    }

    fun clearSearch() {
        _state.value = session.clearSearch()
    }

    override fun onCleared() {
        session.flush()
        super.onCleared()
    }
}
