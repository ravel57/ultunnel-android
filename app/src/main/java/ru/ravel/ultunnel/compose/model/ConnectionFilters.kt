package ru.ravel.ultunnel.compose.model

import io.nekohasekai.libbox.Libbox

enum class ConnectionStateFilter(val libboxValue: Int) {
    All(Libbox.ConnectionStateAll.toInt()),
    Active(Libbox.ConnectionStateActive.toInt()),
    Closed(Libbox.ConnectionStateClosed.toInt()),
}

enum class ConnectionRouteFilter {
    All, Proxy, Direct;

    fun matches(connection: Connection): Boolean = when (this) {
        All -> true
        Proxy -> connection.outboundType != "direct" &&
            connection.outboundType != "block" && connection.outbound != "block" &&
            !connection.rule.contains("reject")
        Direct -> connection.outboundType == "direct" || connection.outbound == "direct"
    }
}

enum class ConnectionSort {
    ByName,
    ByDate,
    ByTraffic,
    ByTrafficTotal,
}
