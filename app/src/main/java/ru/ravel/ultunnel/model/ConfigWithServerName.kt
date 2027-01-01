package ru.ravel.ultunnel.model


data class ConfigWithServerName(
	val subscriptionUrl: String? = null,
	val speedtestBaseUrl: String? = null,
	val olcrtcDocUrl: String? = null,
	val server: String = "",
	val configs: List<String> = emptyList(),
)