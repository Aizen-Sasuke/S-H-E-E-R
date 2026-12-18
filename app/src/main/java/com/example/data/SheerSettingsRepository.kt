package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AspectRatioOption
import com.example.model.SheerPresets
import com.example.model.SheerSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.sheerDataStore: DataStore<Preferences> by preferencesDataStore(name = "sheer_prefs")

class SheerSettingsRepository(private val context: Context) {

  private object Keys {
    val SHOW_GRID = booleanPreferencesKey("show_grid")
    val TACTILE_HAPTICS = booleanPreferencesKey("tactile_haptics")
    val SHUTTER_BLINK = booleanPreferencesKey("shutter_blink")
    val DEFAULT_ASPECT = stringPreferencesKey("default_aspect_ratio")
    val IVORY_GALLERY = booleanPreferencesKey("ivory_gallery_surface")
    val SELECTED_PRESET_ID = stringPreferencesKey("selected_preset_id")
  }

  val settingsFlow: Flow<SheerSettings> =
    context.sheerDataStore.data.map { prefs ->
      val ratioName = prefs[Keys.DEFAULT_ASPECT] ?: AspectRatioOption.RATIO_4_3.name
      val aspectRatio =
        AspectRatioOption.entries.firstOrNull { it.name == ratioName }
          ?: AspectRatioOption.RATIO_4_3

      SheerSettings(
        showGrid = prefs[Keys.SHOW_GRID] ?: true,
        tactileHaptics = prefs[Keys.TACTILE_HAPTICS] ?: true,
        shutterBlink = prefs[Keys.SHUTTER_BLINK] ?: true,
        defaultAspectRatio = aspectRatio,
        ivoryGallerySurface = prefs[Keys.IVORY_GALLERY] ?: true,
      )
    }

  val selectedPresetIdFlow: Flow<String> =
    context.sheerDataStore.data.map { prefs ->
      SheerPresets.normalizePresetId(prefs[Keys.SELECTED_PRESET_ID])
    }

  suspend fun updateShowGrid(enabled: Boolean) {
    context.sheerDataStore.edit { it[Keys.SHOW_GRID] = enabled }
  }

  suspend fun updateTactileHaptics(enabled: Boolean) {
    context.sheerDataStore.edit { it[Keys.TACTILE_HAPTICS] = enabled }
  }

  suspend fun updateShutterBlink(enabled: Boolean) {
    context.sheerDataStore.edit { it[Keys.SHUTTER_BLINK] = enabled }
  }

  suspend fun updateDefaultAspectRatio(option: AspectRatioOption) {
    context.sheerDataStore.edit { it[Keys.DEFAULT_ASPECT] = option.name }
  }

  suspend fun updateIvoryGallerySurface(enabled: Boolean) {
    context.sheerDataStore.edit { it[Keys.IVORY_GALLERY] = enabled }
  }

  suspend fun updateSelectedPresetId(presetId: String) {
    context.sheerDataStore.edit { it[Keys.SELECTED_PRESET_ID] = presetId }
  }
}
