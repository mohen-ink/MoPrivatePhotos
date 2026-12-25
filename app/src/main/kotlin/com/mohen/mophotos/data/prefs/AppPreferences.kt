package com.mohen.mophotos.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "mophotos_settings")

enum class MediaFilter(val label: String) {
    ALL("全部"),
    VIDEOS("视频"),
    IMAGES("图片")
}

enum class SortField(val label: String) {
    IMPORTED_AT("按导入时间"),
    CAPTURED_AT("按原文件时间"),
    NAME("按名称排序"),
    SIZE("按文件大小"),
    DURATION("按视频时长")
}

enum class VideoPlayMode(val label: String) {
    SEQUENTIAL("顺序播放"),
    LIST_LOOP("列表循环"),
    SINGLE_LOOP("单集循环"),
    SHUFFLE("随机播放");

    fun next(): VideoPlayMode {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }
}

data class UserSettings(
    val biometricLockEnabled: Boolean = false,
    val preventScreenshot: Boolean = false,
    val deleteSourceAfterImport: Boolean = true,
    val gridColumns: Int = 3,
    val sortField: SortField = SortField.IMPORTED_AT,
    val sortAscending: Boolean = false,
    val imageVerticalMode: Boolean = false,
    val slideshowIntervalSec: Int = 4,
    val slideshowShuffle: Boolean = false,
    val videoPlayMode: VideoPlayMode = VideoPlayMode.LIST_LOOP,
    val lastKnownAppVersion: String = "",
    val calculatorDisguiseEnabled: Boolean = false,
    val calculatorSecretPin: String = ""
)

class AppPreferences(private val context: Context) {
    private object Keys {
        val BIOMETRIC_LOCK = booleanPreferencesKey("biometric_lock_enabled")
        val PREVENT_SCREENSHOT = booleanPreferencesKey("prevent_screenshot")
        val DELETE_SOURCE = booleanPreferencesKey("delete_source_after_import")
        val GRID_COLUMNS = intPreferencesKey("grid_columns")
        val SORT_FIELD = stringPreferencesKey("sort_field")
        val SORT_ASC = booleanPreferencesKey("sort_ascending")
        val IMAGE_VERTICAL = booleanPreferencesKey("image_vertical_mode")
        val SLIDESHOW_INTERVAL = intPreferencesKey("slideshow_interval_sec")
        val SLIDESHOW_SHUFFLE = booleanPreferencesKey("slideshow_shuffle")
        val VIDEO_PLAY_MODE = stringPreferencesKey("video_play_mode")
        val LAST_KNOWN_VERSION = stringPreferencesKey("last_known_app_version")
        val CALCULATOR_DISGUISE = booleanPreferencesKey("calculator_disguise_enabled")
        val CALCULATOR_PIN = stringPreferencesKey("calculator_secret_pin")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        UserSettings(
            biometricLockEnabled = prefs[Keys.BIOMETRIC_LOCK] ?: false,
            preventScreenshot = prefs[Keys.PREVENT_SCREENSHOT] ?: false,
            deleteSourceAfterImport = prefs[Keys.DELETE_SOURCE] ?: true,
            gridColumns = (prefs[Keys.GRID_COLUMNS] ?: 3).coerceIn(2, 5),
            sortField = prefs[Keys.SORT_FIELD]?.let {
                runCatching { SortField.valueOf(it) }.getOrNull()
            } ?: SortField.IMPORTED_AT,
            sortAscending = prefs[Keys.SORT_ASC] ?: false,
            imageVerticalMode = prefs[Keys.IMAGE_VERTICAL] ?: false,
            slideshowIntervalSec = (prefs[Keys.SLIDESHOW_INTERVAL] ?: 4).coerceIn(2, 15),
            slideshowShuffle = prefs[Keys.SLIDESHOW_SHUFFLE] ?: false,
            videoPlayMode = prefs[Keys.VIDEO_PLAY_MODE]?.let {
                runCatching { VideoPlayMode.valueOf(it) }.getOrNull()
            } ?: VideoPlayMode.LIST_LOOP,
            lastKnownAppVersion = prefs[Keys.LAST_KNOWN_VERSION] ?: "",
            calculatorDisguiseEnabled = prefs[Keys.CALCULATOR_DISGUISE] ?: false,
            calculatorSecretPin = prefs[Keys.CALCULATOR_PIN] ?: ""
        )
    }

    suspend fun setBiometricLockEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BIOMETRIC_LOCK] = enabled }
    }

    suspend fun setPreventScreenshot(enabled: Boolean) {
        context.dataStore.edit { it[Keys.PREVENT_SCREENSHOT] = enabled }
    }

    suspend fun setDeleteSourceAfterImport(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DELETE_SOURCE] = enabled }
    }

    suspend fun setGridColumns(columns: Int) {
        context.dataStore.edit { it[Keys.GRID_COLUMNS] = columns.coerceIn(2, 5) }
    }

    suspend fun setSort(field: SortField, ascending: Boolean) {
        context.dataStore.edit {
            it[Keys.SORT_FIELD] = field.name
            it[Keys.SORT_ASC] = ascending
        }
    }

    suspend fun setImageVerticalMode(vertical: Boolean) {
        context.dataStore.edit { it[Keys.IMAGE_VERTICAL] = vertical }
    }

    suspend fun setSlideshowConfig(intervalSec: Int, shuffle: Boolean) {
        context.dataStore.edit {
            it[Keys.SLIDESHOW_INTERVAL] = intervalSec.coerceIn(2, 15)
            it[Keys.SLIDESHOW_SHUFFLE] = shuffle
        }
    }

    suspend fun setVideoPlayMode(mode: VideoPlayMode) {
        context.dataStore.edit { it[Keys.VIDEO_PLAY_MODE] = mode.name }
    }

    suspend fun setLastKnownAppVersion(version: String) {
        context.dataStore.edit { it[Keys.LAST_KNOWN_VERSION] = version }
    }

    suspend fun setCalculatorDisguise(enabled: Boolean, pin: String? = null) {
        context.dataStore.edit { prefs ->
            prefs[Keys.CALCULATOR_DISGUISE] = enabled
            if (!pin.isNullOrBlank()) {
                prefs[Keys.CALCULATOR_PIN] = pin
            }
        }
    }
}
