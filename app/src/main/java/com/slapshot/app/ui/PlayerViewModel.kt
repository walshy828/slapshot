package com.slapshot.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.slapshot.app.data.Player
import com.slapshot.app.data.PlayerDao
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PlayerViewModel(private val dao: PlayerDao) : ViewModel() {
    /** Null until the first load, so screens don't flash an empty roster. */
    val players: StateFlow<List<Player>?> = dao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun save(player: Player, onSaved: (Long) -> Unit = {}) = viewModelScope.launch { onSaved(dao.upsert(player)) }
    fun delete(player: Player) = viewModelScope.launch { dao.delete(player) }
}
