package ru.ravel.ultunnel.compose.screen.connections

import androidx.lifecycle.viewModelScope
import io.nekohasekai.libbox.ConnectionEvents
import io.nekohasekai.libbox.Connections
import ru.ravel.ultunnel.compose.base.BaseViewModel
import ru.ravel.ultunnel.compose.base.ScreenEvent
import ru.ravel.ultunnel.compose.model.Connection
import ru.ravel.ultunnel.compose.model.ConnectionRouteFilter
import ru.ravel.ultunnel.compose.model.ConnectionSort
import ru.ravel.ultunnel.compose.model.ConnectionStateFilter
import ru.ravel.ultunnel.ktx.toList
import ru.ravel.ultunnel.utils.AppLifecycleObserver
import ru.ravel.ultunnel.utils.CommandClient
import ru.ravel.ultunnel.utils.CommandTarget
import ru.ravel.ultunnel.utils.RemoteControlManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ru.ravel.ultunnel.constant.Status
import java.util.concurrent.atomic.AtomicLong

data class ConnectionsUiState(
    val connections: List<Connection> = emptyList(),
    val allConnections: List<Connection> = emptyList(),
    val isLoading: Boolean = false,
    val stateFilter: ConnectionStateFilter = ConnectionStateFilter.Active,
    val routeFilter: ConnectionRouteFilter = ConnectionRouteFilter.All,
    val sort: ConnectionSort = ConnectionSort.ByDate,
    val searchText: String = "",
    val isSearchActive: Boolean = false,
)

sealed class ConnectionsEvent : ScreenEvent {
    data class ConnectionClosed(val id: String) : ConnectionsEvent()
    data object AllConnectionsClosed : ConnectionsEvent()
}

class ConnectionsViewModel :
    BaseViewModel<ConnectionsUiState, ConnectionsEvent>(),
    CommandClient.Handler {
    private val commandClient = CommandClient(
        viewModelScope,
        CommandClient.ConnectionType.Connections,
        this,
    )

    private val _serviceStatus = MutableStateFlow(Status.Stopped)
    val serviceStatus = _serviceStatus.asStateFlow()
    private var lastServiceStatus: Status = Status.Stopped

    private val _visibleCount = MutableStateFlow(0)

    private var connectionsStore: Connections? = null
    private val connectionsMutex = Mutex()
    private val connectionsGeneration = AtomicLong(0)

    override fun createInitialState() = ConnectionsUiState()

    init {
        viewModelScope.launch {
            _visibleCount.map { it > 0 }.distinctUntilChanged().collectLatest { visible ->
                if (visible) {
                    while (true) {
                        delay(1_000)
                        if (currentState.allConnections.any { !it.isActive }) requestConnectionsRefresh()
                    }
                }
            }
        }

        viewModelScope.launch {
            combine(
                AppLifecycleObserver.isForeground,
                AppLifecycleObserver.isScreenOn,
                _visibleCount,
                _serviceStatus,
                combine(
                    RemoteControlManager.remoteServer,
                    RemoteControlManager.isConnected,
                ) { remoteServer, remoteConnected -> remoteServer?.id to remoteConnected },
            ) { foreground, screenOn, visibleCount, status, (remoteServerId, remoteConnected) ->
                val serviceReady = if (remoteServerId != null) remoteConnected else status == Status.Started
                val shouldConnect = foreground && screenOn && visibleCount > 0 && serviceReady
                shouldConnect to remoteServerId
            }.distinctUntilChanged().collect { (shouldConnect, _) ->
                if (shouldConnect) {
                    updateState { copy(isLoading = true) }
                    commandClient.connect()
                } else {
                    commandClient.disconnect()
                }
            }
        }
    }

    fun setVisible(visible: Boolean) {
        _visibleCount.value += if (visible) 1 else -1
    }

    override fun onCleared() {
        super.onCleared()
        commandClient.disconnect()
    }

    private suspend fun handleServiceStatusChange(status: Status) {
        if (RemoteControlManager.remoteServer.value != null) {
            return
        }
        if (status != Status.Started) {
            withContext(Dispatchers.Default) {
                connectionsMutex.withLock {
                    connectionsStore = null
                }
                connectionsGeneration.incrementAndGet()
            }
            updateState {
                copy(connections = emptyList(), allConnections = emptyList(), isLoading = false)
            }
        }
    }

    fun updateServiceStatus(status: Status) {
        if (status == lastServiceStatus) return
        lastServiceStatus = status
        viewModelScope.launch {
            _serviceStatus.emit(status)
            handleServiceStatusChange(status)
        }
    }

    fun setStateFilter(filter: ConnectionStateFilter) {
        updateState { copy(stateFilter = filter) }
        requestConnectionsRefresh()
    }

    fun setRouteFilter(filter: ConnectionRouteFilter) {
        updateState { copy(routeFilter = filter) }
        requestConnectionsRefresh()
    }

    fun setSort(sort: ConnectionSort) {
        updateState { copy(sort = sort) }
        requestConnectionsRefresh()
    }

    fun setSearchText(text: String) {
        updateState { copy(searchText = text) }
        requestConnectionsRefresh()
    }

    fun toggleSearch() {
        val newSearchActive = !currentState.isSearchActive
        updateState {
            copy(
                isSearchActive = newSearchActive,
                searchText = if (newSearchActive) searchText else "",
            )
        }
        if (!newSearchActive) {
            requestConnectionsRefresh()
        }
    }

    fun closeConnection(connectionId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                CommandTarget.standaloneClient().closeConnection(connectionId)
                withContext(Dispatchers.Main) {
                    sendEvent(ConnectionsEvent.ConnectionClosed(connectionId))
                }
            } catch (e: Exception) {
                sendError(e)
            }
        }
    }

    fun closeAllConnections() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                CommandTarget.standaloneClient().closeConnections()
                withContext(Dispatchers.Main) {
                    sendEvent(ConnectionsEvent.AllConnectionsClosed)
                }
            } catch (e: Exception) {
                sendError(e)
            }
        }
    }

    override fun onDisconnected() {
        viewModelScope.launch(Dispatchers.Default) {
            connectionsMutex.withLock {
                connectionsStore = null
            }
            connectionsGeneration.incrementAndGet()
            withContext(Dispatchers.Main) {
                updateState {
                    copy(connections = emptyList(), allConnections = emptyList(), isLoading = false)
                }
            }
        }
    }

    override fun writeConnectionEvents(events: ConnectionEvents) {
        viewModelScope.launch(Dispatchers.Default) {
            val generation = connectionsGeneration.get()
            val snapshot = connectionsMutex.withLock {
                if (connectionsStore == null) {
                    connectionsStore = Connections()
                }
                val store = connectionsStore ?: return@withLock null
                store.applyEvents(events)
                buildConnectionLists(store, uiState.value)
            } ?: return@launch
            if (connectionsGeneration.get() != generation) {
                return@launch
            }
            withContext(Dispatchers.Main) {
                if (connectionsGeneration.get() != generation) {
                    return@withContext
                }
                updateState {
                    copy(
                        connections = snapshot.connections,
                        allConnections = snapshot.allConnections,
                        isLoading = false,
                    )
                }
            }
        }
    }

    private fun requestConnectionsRefresh() {
        viewModelScope.launch(Dispatchers.Default) {
            val generation = connectionsGeneration.get()
            val snapshot = connectionsMutex.withLock {
                val store = connectionsStore ?: return@withLock null
                buildConnectionLists(store, uiState.value)
            } ?: return@launch
            if (connectionsGeneration.get() != generation) {
                return@launch
            }
            withContext(Dispatchers.Main) {
                if (connectionsGeneration.get() != generation) {
                    return@withContext
                }
                updateState {
                    copy(
                        connections = snapshot.connections,
                        allConnections = snapshot.allConnections,
                        isLoading = false,
                    )
                }
            }
        }
    }

    private fun buildConnectionLists(
        connections: Connections,
        currentState: ConnectionsUiState,
    ): ConnectionLists {
        connections.filterState(ConnectionStateFilter.All.libboxValue)
        val closedCutoff = System.currentTimeMillis() - 60_000
        val allConnectionList = connections.iterator().toList()
            .filter { it.outboundType != "dns" && (it.closedAt == 0L || it.closedAt > closedCutoff) }
            .map(Connection::from)

        val comparator = when (currentState.sort) {
            ConnectionSort.ByName -> compareBy(String.CASE_INSENSITIVE_ORDER) { it: Connection -> it.displayDestination }
            ConnectionSort.ByDate -> compareByDescending<Connection> { it.createdAt }
            ConnectionSort.ByTraffic -> compareByDescending<Connection> { it.upload + it.download }
            ConnectionSort.ByTrafficTotal -> compareByDescending<Connection> { it.uploadTotal + it.downloadTotal }
        }
        val connectionList = allConnectionList
            .filter {
                when (currentState.stateFilter) {
                    ConnectionStateFilter.All -> true
                    ConnectionStateFilter.Active -> it.isActive
                    ConnectionStateFilter.Closed -> !it.isActive
                }
            }
            .filter { currentState.routeFilter.matches(it) && it.performSearch(currentState.searchText) }
            .sortedWith(comparator.thenBy { it.id })

        return ConnectionLists(
            connections = connectionList,
            allConnections = allConnectionList,
        )
    }

    private data class ConnectionLists(
        val connections: List<Connection>,
        val allConnections: List<Connection>,
    )
}
