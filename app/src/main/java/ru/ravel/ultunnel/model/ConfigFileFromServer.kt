package ru.ravel.ultunnel.model

data class ConfigFileFromServer(
	val name: String,
	val content: String,
	val subscriptionUrl: String? = null,
	val speedtestBaseUrl: String? = null,
	val olcrtcDocUrl: String? = null,
)
