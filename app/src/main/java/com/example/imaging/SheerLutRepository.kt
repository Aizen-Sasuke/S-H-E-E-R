package com.example.imaging

import android.content.Context
import android.content.res.AssetManager
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

class LutAssetLoadException(
  message: String,
  cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * Thread-safe loader and in-memory cache for bundled `.cube` 3D LUT assets.
 * Parses each `.cube` asset once via [CubeLutParser] and reuses the immutable [CubeLut]
 * across live OpenGL preview and full-resolution CPU photo capture.
 *
 * Missing or malformed assets always fail explicitly with [LutAssetLoadException] rather than
 * silently substituting an identity table.
 */
class SheerLutRepository(
  private val assetOpener: (String) -> InputStream,
) {
  constructor(assetManager: AssetManager) : this({ path -> assetManager.open(path) })
  constructor(context: Context) : this(context.applicationContext.assets)

  private val cache = ConcurrentHashMap<String, CubeLut>()

  fun getCached(assetPath: String): CubeLut? = cache[assetPath]

  fun loadLut(assetPath: String): CubeLut {
    cache[assetPath]?.let { return it }
    synchronized(cache) {
      cache[assetPath]?.let { return it }
      val parsed =
        try {
          assetOpener(assetPath).use { stream ->
            CubeLutParser.parse(stream)
          }
        } catch (e: CubeLutValidationException) {
          throw LutAssetLoadException(
            "Malformed .cube LUT asset '$assetPath': ${e.message}",
            e,
          )
        } catch (t: Throwable) {
          throw LutAssetLoadException(
            "Unable to load LUT asset '$assetPath': ${t.localizedMessage ?: t.javaClass.simpleName}",
            t,
          )
        }
      cache[assetPath] = parsed
      return parsed
    }
  }

  fun preload(assetPaths: Iterable<String>) {
    assetPaths.forEach { loadLut(it) }
  }

  fun cachedCount(): Int = cache.size

  fun clearCache() {
    cache.clear()
  }
}
