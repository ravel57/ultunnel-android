package ru.ravel.ultunnel.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import ru.ravel.ultunnel.database.Profile
import ru.ravel.ultunnel.database.ProfileManager
import ru.ravel.ultunnel.database.Settings

/**
 * Рейтинг профилей по последней проверке (как profile_ranking на десктопе): имена от лучшего
 * к худшему, недоступные не попадают. Профили сопоставляются по имени — id меняются при
 * пересоздании профилей.
 */
object ProfileRanking {

	fun names(): List<String> = parse(Settings.profileRanking)

	fun update(names: List<String>) {
		Settings.profileRanking = JSONArray(names.distinct()).toString()
	}

	fun parse(raw: String): List<String> = runCatching {
		if (raw.isBlank()) return@runCatching emptyList()
		val array = JSONArray(raw)
		(0 until array.length()).mapNotNull { array.optString(it).takeIf { s -> s.isNotEmpty() } }
	}.getOrDefault(emptyList())

	/** Сначала профили из рейтинга в его порядке, затем остальные в исходном порядке. */
	fun <T> order(items: List<T>, ranking: List<String>, name: (T) -> String): List<T> {
		val position = ranking.withIndex().associate { (i, n) -> n to i }
		return items.withIndex()
			.sortedWith(compareBy({ position[name(it.value)] ?: Int.MAX_VALUE }, { it.index }))
			.map { it.value }
	}

	/** Лучший существующий профиль по рейтингу; null — рейтинга нет. */
	fun best(profiles: List<Profile>, ranking: List<String> = names()): Profile? =
		ranking.firstNotNullOfOrNull { n -> profiles.firstOrNull { it.name == n } }

	/**
	 * Если включён автовыбор — выбирает лучший по рейтингу профиль перед подключением.
	 * @return true, если выбор изменился.
	 */
	suspend fun applyAutoBest(): Boolean {
		if (!Settings.autoBestServer) return false
		val best = best(ProfileManager.list()) ?: return false
		if (best.id == Settings.selectedProfile) return false
		Settings.selectedProfile = best.id
		Settings.dataStore.flush()
		withContext(Dispatchers.Main) { ProfileManager.notifySelectionChanged() }
		return true
	}
}
