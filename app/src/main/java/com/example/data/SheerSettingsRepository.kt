package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AntiFlickerMode
import com.example.model.AspectRatioOption
import com.example.model.CompositionGridMode
import com.example.model.GoldenSpiralOrientation
import com.example.model.PhotoSavingMode
import com.example.model.SheerPresets
import com.example.model.SheerResolutionResolver
import com.example.model.SheerSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.sheerDataStore: DataStore<Preferences> by preferencesDataStore(name = "sheer_prefs")

class SheerSettingsRepository internal constructor(
  private val dataStore: DataStore<Preferences>,
) {

  constructor(context: Context) : this(context.applicationContext.sheerDataStore)

  private object Keys {
    val SHOW_GRID = booleanPreferencesKey("show_grid")
    val COMPOSITION_GRID = stringPreferencesKey("composition_grid")
    val GOLDEN_SPIRAL_ORIENTATION = stringPreferencesKey("golden_spiral_orientation")
    val PREFERRED_CAPTURE_RESOLUTION = stringPreferencesKey("preferred_capture_resolution")
    val TACTILE_HAPTICS = booleanPreferencesKey("tactile_haptics")
    val SHUTTER_SOUND = booleanPreferencesKey("shutter_sound")
    val SHUTTER_BLINK = booleanPreferencesKey("shutter_blink")
    val ANTI_FLICKER_MODE = stringPreferencesKey("anti_flicker_mode")
    val PHOTO_SAVING_MODE = stringPreferencesKey("photo_saving_mode")
    val DEFAULT_ASPECT = stringPreferencesKey("default_aspect_ratio")
    val IVORY_GALLERY = booleanPreferencesKey("ivory_gallery_surface")
    val SELECTED_PRESET_ID = stringPreferencesKey("selected_preset_id")
    val FAVORITE_PHOTO_URIS = stringSetPreferencesKey("favorite_photo_uris")
    val FAVORITE_CAMERA_IDS = stringSetPreferencesKey("favorite_camera_ids")
  }

  val settingsFlow: Flow<SheerSettings> =
    dataStore.data.map { prefs ->
      val ratioName = prefs[Keys.DEFAULT_ASPECT] ?: AspectRatioOption.RATIO_4_3.name
      val aspectRatio =
        AspectRatioOption.entries.firstOrNull { it.name == ratioName }
          ?: AspectRatioOption.RATIO_4_3
      val legacyShowGrid = prefs[Keys.SHOW_GRID]
      val compositionGrid =
        CompositionGridMode.fromKey(
          raw = prefs[Keys.COMPOSITION_GRID],
          legacyShowGrid = legacyShowGrid,
        )
      val spiralOrientation =
        GoldenSpiralOrientation.fromKey(prefs[Keys.GOLDEN_SPIRAL_ORIENTATION])
      val preferredResolution =
        prefs[Keys.PREFERRED_CAPTURE_RESOLUTION]?.takeIf { it.isNotBlank() }
          ?: SheerResolutionResolver.PREF_AUTO

      SheerSettings(
        showGrid = compositionGrid.isVisible,
        compositionGrid = compositionGrid,
        goldenSpiralOrientation = spiralOrientation,
        preferredCaptureResolution = preferredResolution,
        tactileHaptics = prefs[Keys.TACTILE_HAPTICS] ?: true,
        shutterSound = prefs[Keys.SHUTTER_SOUND] ?: true,
        shutterBlink = prefs[Keys.SHUTTER_BLINK] ?: true,
        antiFlickerMode = AntiFlickerMode.fromKey(prefs[Keys.ANTI_FLICKER_MODE]),
        photoSavingMode = PhotoSavingMode.fromKey(prefs[Keys.PHOTO_SAVING_MODE]),
        defaultAspectRatio = aspectRatio,
        ivoryGallerySurface = prefs[Keys.IVORY_GALLERY] ?: true,
      )
    }

  val selectedPresetIdFlow: Flow<String> =
    dataStore.data.map { prefs ->
      SheerPresets.normalizePresetId(prefs[Keys.SELECTED_PRESET_ID])
    }

  val favoritePhotoUrisFlow: Flow<Set<String>> =
    dataStore.data.map { prefs ->
      prefs[Keys.FAVORITE_PHOTO_URIS] ?: emptySet()
    }

  val favoriteCameraIdsFlow: Flow<Set<String>> =
    dataStore.data.map { prefs ->
      prefs[Keys.FAVORITE_CAMERA_IDS]?.map { SheerPresets.normalizePresetId(it) }?.toSet()
        ?: emptySet()
    }

  suspend fun updateShowGrid(enabled: Boolean) {
    dataStore.edit {
      it[Keys.SHOW_GRID] = enabled
      it[Keys.COMPOSITION_GRID] =
        (if (enabled) CompositionGridMode.RULE_OF_THIRDS else CompositionGridMode.OFF).key
    }
  }

  suspend fun updateCompositionGrid(mode: CompositionGridMode) {
    dataStore.edit {
      it[Keys.COMPOSITION_GRID] = mode.key
      it[Keys.SHOW_GRID] = mode.isVisible
    }
  }

  suspend fun updateGoldenSpiralOrientation(orientation: GoldenSpiralOrientation) {
    dataStore.edit { it[Keys.GOLDEN_SPIRAL_ORIENTATION] = orientation.key }
  }

  suspend fun updatePreferredCaptureResolution(resolutionKey: String) {
    val sanitized = resolutionKey.trim().ifEmpty { SheerResolutionResolver.PREF_AUTO }
    dataStore.edit { it[Keys.PREFERRED_CAPTURE_RESOLUTION] = sanitized }
  }

  suspend fun updateTactileHaptics(enabled: Boolean) {
    dataStore.edit { it[Keys.TACTILE_HAPTICS] = enabled }
  }

  suspend fun updateShutterSound(enabled: Boolean) {
    dataStore.edit { it[Keys.SHUTTER_SOUND] = enabled }
  }

  suspend fun updateShutterBlink(enabled: Boolean) {
    dataStore.edit { it[Keys.SHUTTER_BLINK] = enabled }
  }

  suspend fun updateAntiFlickerMode(mode: AntiFlickerMode) {
    dataStore.edit { it[Keys.ANTI_FLICKER_MODE] = mode.key }
  }

  suspend fun updatePhotoSavingMode(mode: PhotoSavingMode) {
    dataStore.edit { it[Keys.PHOTO_SAVING_MODE] = mode.key }
  }

  suspend fun updateDefaultAspectRatio(option: AspectRatioOption) {
    dataStore.edit { it[Keys.DEFAULT_ASPECT] = option.name }
  }

  suspend fun updateIvoryGallerySurface(enabled: Boolean) {
    dataStore.edit { it[Keys.IVORY_GALLERY] = enabled }
  }

  suspend fun updateSelectedPresetId(presetId: String) {
    dataStore.edit { it[Keys.SELECTED_PRESET_ID] = presetId }
  }

  suspend fun toggleFavoritePhoto(photoUri: String): Boolean {
    var nowFavorite = false
    dataStore.edit { prefs ->
      val updated = prefs[Keys.FAVORITE_PHOTO_URIS]?.toMutableSet() ?: mutableSetOf()
      nowFavorite =
        if (updated.contains(photoUri)) {
          updated.remove(photoUri)
          false
        } else {
          updated.add(photoUri)
          true
        }
      prefs[Keys.FAVORITE_PHOTO_URIS] = updated
    }
    return nowFavorite
  }

  suspend fun removeFavoritePhotos(photoUris: Iterable<String>) {
    val toRemove = photoUris.toSet()
    if (toRemove.isEmpty()) return
    dataStore.edit { prefs ->
      val current = prefs[Keys.FAVORITE_PHOTO_URIS] ?: return@edit
      val updated = current - toRemove
      if (updated.size != current.size) {
        prefs[Keys.FAVORITE_PHOTO_URIS] = updated
      }
    }
  }

  suspend fun toggleFavoriteCamera(cameraId: String): Boolean {
    val normalizedId = SheerPresets.normalizePresetId(cameraId)
    var nowFavorite = false
    dataStore.edit { prefs ->
      val updated =
        prefs[Keys.FAVORITE_CAMERA_IDS]?.map { SheerPresets.normalizePresetId(it) }?.toMutableSet()
          ?: mutableSetOf()
      nowFavorite =
        if (updated.contains(normalizedId)) {
          updated.remove(normalizedId)
          false
        } else {
          updated.add(normalizedId)
          true
        }
      prefs[Keys.FAVORITE_CAMERA_IDS] = updated
    }
    return nowFavorite
  }
}
