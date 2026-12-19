/*
 * OpenGL ES 2.0 3D LUT preview shader adapted under Apache License 2.0:
 * - Android GPUImage (`GPUImageLookupFilter`, `GPUImageSharpenFilter`,
 *   Copyright (C) 2018 CyberAgent, Inc., Apache-2.0):
 *   2D tiled 3D-LUT atlas sampling, half-texel inset clamp, dual-slice Z interpolation (`mix`),
 *   and 5-tap cross unsharp mask concept (extended with halo clamping).
 * - AndroidX Media3 (`SingleColorLut`, Copyright 2022 The Android Open Source Project, Apache-2.0):
 *   RGB cube domain normalization and LUT dimension generalization.
 * - Hash without Sine (`hash32`, https://www.shadertoy.com/view/4djSRW,
 *   Copyright (c) 2014 David Hoskins, MIT License):
 *   Sine-free deterministic 3-channel spatial hash compatible with OpenGL ES 2.0 (GLSL ES 1.00).
 */
package com.example.imaging

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraEffect
import androidx.camera.core.SurfaceOutput
import androidx.camera.core.SurfaceProcessor
import androidx.camera.core.SurfaceRequest
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * CameraX Preview CameraEffect backed by a single-pass OpenGL ES 2.0 SurfaceProcessor.
 * Runs on a dedicated GL thread, reuses EGL/shader/VBO/LUT-texture resources across frames,
 * and applies ImagingProfileSpec changes immediately without restarting the camera.
 */
class SheerPreviewCameraEffect(
  val processor: SheerGlPreviewProcessor,
) : CameraEffect(PREVIEW, processor.executor, processor, { error -> processor.notifyExternalError(error) })

class SheerGlPreviewProcessor(
  initialProfile: ImagingProfileSpec,
  private val onProcessingError: (Throwable) -> Unit = {},
) : SurfaceProcessor {

  @Volatile private var currentProfile: ImagingProfileSpec = initialProfile
  private val isReleased = AtomicBoolean(false)
  private val hasFailed = AtomicBoolean(false)

  private val glThread = HandlerThread("SheerGlPreview").apply { start() }
  private val glHandler = Handler(glThread.looper)
  val executor: Executor = Executor { runnable ->
    if (!isReleased.get() && glThread.isAlive) {
      glHandler.post(runnable)
    }
  }

  private var eglDisplay: EGLDisplay? = EGL14.EGL_NO_DISPLAY
  private var eglContext: EGLContext? = EGL14.EGL_NO_CONTEXT
  private var eglConfig: EGLConfig? = null
  private var pbufferSurface: EGLSurface? = EGL14.EGL_NO_SURFACE

  private var glProgram = 0
  private var oesTextureId = 0
  private var lutTextureId = 0
  private var uploadedLut: CubeLut? = null
  private var lutUploadBuffer: ByteBuffer? = null
  private var maxTextureSize = 0
  private var supportsFragmentHighp = true

  private var aPositionLoc = -1
  private var aTexCoordLoc = -1
  private var uTexMatrixLoc = -1
  private var uTextureLoc = -1
  private var uLutTextureLoc = -1
  private var uEnabledLoc = -1
  private var uLutEnabledLoc = -1
  private var uLutIntensityLoc = -1
  private var uLutSizeLoc = -1
  private var uLutColsLoc = -1
  private var uLutTileStepLoc = -1
  private var uLutSampleScaleLoc = -1
  private var uLutHalfTexelLoc = -1
  private var uLutDomainMinLoc = -1
  private var uLutDomainInvRangeLoc = -1
  private var uMonoEnabledLoc = -1
  private var uMonoWeightsLoc = -1
  private var uContrastLoc = -1
  private var uSaturationLoc = -1
  private var uShadowLiftLoc = -1
  private var uHighlightRollOffLoc = -1
  private var uNoiseAmountLoc = -1
  private var uChromaNoiseAmountLoc = -1
  private var uShadowNoiseBoostLoc = -1
  private var uSharpeningLoc = -1
  private var uSharpenStepUvLoc = -1
  private var uTemperatureLoc = -1
  private var uTintLoc = -1
  private var uVignetteLoc = -1
  private var uBloomLoc = -1
  private var uPixelScaleLoc = -1
  private var uPixelCellsLoc = -1
  private var uResolutionLoc = -1

  private var inputSurfaceTexture: SurfaceTexture? = null
  private var inputSurface: Surface? = null
  private var currentOutput: SurfaceOutput? = null
  private var outputEglSurface: EGLSurface? = EGL14.EGL_NO_SURFACE
  private var outputSize: Size = Size(1, 1)

  // Pre-allocated per-processor buffers (zero per-frame allocations)
  private val rawTexMatrix = FloatArray(16)
  private val finalTexMatrix = FloatArray(16)
  private val quadVerticesBuffer: FloatBuffer =
    ByteBuffer.allocateDirect(QUAD_VERTICES.size * 4)
      .order(ByteOrder.nativeOrder())
      .asFloatBuffer()
      .apply {
        put(QUAD_VERTICES)
        position(0)
      }
  private val texCoordsBuffer: FloatBuffer =
    ByteBuffer.allocateDirect(TEX_COORDS.size * 4)
      .order(ByteOrder.nativeOrder())
      .asFloatBuffer()
      .apply {
        put(TEX_COORDS)
        position(0)
      }

  fun updateProfile(profile: ImagingProfileSpec) {
    currentProfile = profile
  }

  fun activeProfile(): ImagingProfileSpec = currentProfile

  fun isActiveAndHealthy(): Boolean = !isReleased.get() && !hasFailed.get()

  internal fun isProcessorReleased(): Boolean = isReleased.get()

  internal fun hasProcessorFailed(): Boolean = hasFailed.get()

  internal fun isGlThreadAlive(): Boolean = glThread.isAlive

  fun notifyExternalError(error: Throwable) {
    failAndRelease(error)
  }

  override fun onInputSurface(request: SurfaceRequest) {
    if (isReleased.get() || hasFailed.get()) {
      request.willNotProvideSurface()
      return
    }
    val posted =
      runCatching {
          glHandler.post {
            if (isReleased.get() || hasFailed.get()) {
              request.willNotProvideSurface()
              return@post
            }
            try {
              ensureGlInitialized()
              releaseInputResources()

              val size = request.resolution
              val st =
                SurfaceTexture(oesTextureId).apply {
                  setDefaultBufferSize(size.width, size.height)
                  setOnFrameAvailableListener({ renderCurrentFrame() }, glHandler)
                }
              val surface = Surface(st)
              inputSurfaceTexture = st
              inputSurface = surface

              request.provideSurface(surface, executor) {
                st.setOnFrameAvailableListener(null)
                if (inputSurfaceTexture === st) {
                  releaseInputResources()
                } else {
                  runCatching { st.release() }
                  runCatching { surface.release() }
                }
              }
            } catch (t: Throwable) {
              request.willNotProvideSurface()
              failAndRelease(t)
            }
          }
        }
        .getOrDefault(false)
    if (!posted) {
      request.willNotProvideSurface()
    }
  }

  override fun onOutputSurface(surfaceOutput: SurfaceOutput) {
    if (isReleased.get() || hasFailed.get()) {
      surfaceOutput.close()
      return
    }
    val posted =
      runCatching {
          glHandler.post {
            if (isReleased.get() || hasFailed.get()) {
              surfaceOutput.close()
              return@post
            }
            try {
              ensureGlInitialized()
              closeOutputResources()

              currentOutput = surfaceOutput
              outputSize = surfaceOutput.size

              val surface =
                surfaceOutput.getSurface(executor) { event ->
                  if (event.eventCode == SurfaceOutput.Event.EVENT_REQUEST_CLOSE &&
                    currentOutput === surfaceOutput
                  ) {
                    closeOutputResources()
                  }
                }

              val display = eglDisplay ?: error("EGLDisplay not initialized")
              val config = eglConfig ?: error("Missing EGLConfig")
              val windowSurface =
                EGL14.eglCreateWindowSurface(
                  display,
                  config,
                  surface,
                  intArrayOf(EGL14.EGL_NONE),
                  0,
                )
              if (windowSurface == null || windowSurface == EGL14.EGL_NO_SURFACE) {
                error("eglCreateWindowSurface failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
              }
              outputEglSurface = windowSurface
            } catch (t: Throwable) {
              runCatching { surfaceOutput.close() }
              failAndRelease(t)
            }
          }
        }
        .getOrDefault(false)
    if (!posted) {
      surfaceOutput.close()
    }
  }

  fun release() {
    if (!isReleased.compareAndSet(false, true)) return
    val cleanup = Runnable {
      releaseInputResources()
      closeOutputResources()
      releaseGlResources()
      glThread.quitSafely()
    }
    if (Thread.currentThread() === glThread) {
      cleanup.run()
    } else if (!glHandler.post(cleanup)) {
      glThread.quitSafely()
    }
  }

  private fun failAndRelease(error: Throwable) {
    val firstFailure = hasFailed.compareAndSet(false, true)
    release()
    if (firstFailure) {
      onProcessingError(error)
    }
  }

  private fun renderCurrentFrame() {
    if (isReleased.get() || hasFailed.get()) return
    val st = inputSurfaceTexture ?: return
    val out = currentOutput
    val eglOut = outputEglSurface
    val fallbackPbuffer = pbufferSurface

    try {
      val targetSurface =
        if (eglOut != null && eglOut != EGL14.EGL_NO_SURFACE) eglOut
        else fallbackPbuffer ?: return
      makeCurrent(targetSurface)
      st.updateTexImage()

      if (out == null || eglOut == null || eglOut == EGL14.EGL_NO_SURFACE) {
        return
      }

      st.getTransformMatrix(rawTexMatrix)
      out.updateTransformMatrix(finalTexMatrix, rawTexMatrix)

      GLES20.glViewport(0, 0, outputSize.width.coerceAtLeast(1), outputSize.height.coerceAtLeast(1))
      GLES20.glUseProgram(glProgram)

      GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
      GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
      GLES20.glUniform1i(uTextureLoc, 0)
      GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, finalTexMatrix, 0)

      val profile = currentProfile
      val lutSpec = profile.lut
      val activeLut = if (!profile.isIdentity && lutSpec != null && lutSpec.intensity > 0f) lutSpec else null

      GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
      GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTextureId)
      GLES20.glUniform1i(uLutTextureLoc, 1)

      if (activeLut != null) {
        val lut = activeLut.lut
        if (uploadedLut != lut) {
          if (maxTextureSize > 0 &&
            (lut.atlasWidth > maxTextureSize || lut.atlasHeight > maxTextureSize)
          ) {
            error(
              "LUT atlas ${lut.atlasWidth}x${lut.atlasHeight} exceeds GPU GL_MAX_TEXTURE_SIZE=$maxTextureSize",
            )
          }
          if (!supportsFragmentHighp) {
            error(
              "GPU lacks fragment highp float precision required for ${lut.size}^3 LUT preview",
            )
          }
          GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
          val requiredBytes = lut.rgbaAtlasByteSize
          val existing = lutUploadBuffer
          val lutBuffer =
            if (existing != null && existing.capacity() >= requiredBytes) {
              existing
            } else {
              ByteBuffer.allocateDirect(requiredBytes).order(ByteOrder.nativeOrder()).also {
                lutUploadBuffer = it
              }
            }
          lut.writeRgbaInto(lutBuffer)
          GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            lut.atlasWidth,
            lut.atlasHeight,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            lutBuffer,
          )
          val uploadErr = GLES20.glGetError()
          if (uploadErr != GLES20.GL_NO_ERROR) {
            error("LUT glTexImage2D failed: 0x${Integer.toHexString(uploadErr)}")
          }
          uploadedLut = lut
        }
        val atlasW = lut.atlasWidth.toFloat()
        val atlasH = lut.atlasHeight.toFloat()
        val maxIdx = (lut.size - 1).toFloat()
        GLES20.glUniform1f(uLutEnabledLoc, 1f)
        GLES20.glUniform1f(uLutIntensityLoc, activeLut.intensity)
        GLES20.glUniform1f(uLutSizeLoc, lut.size.toFloat())
        GLES20.glUniform1f(uLutColsLoc, lut.gridCols.toFloat())
        GLES20.glUniform2f(uLutTileStepLoc, lut.size / atlasW, lut.size / atlasH)
        GLES20.glUniform2f(uLutSampleScaleLoc, maxIdx / atlasW, maxIdx / atlasH)
        GLES20.glUniform2f(uLutHalfTexelLoc, 0.5f / atlasW, 0.5f / atlasH)
        GLES20.glUniform3f(uLutDomainMinLoc, lut.domainMinR, lut.domainMinG, lut.domainMinB)
        GLES20.glUniform3f(
          uLutDomainInvRangeLoc,
          lut.domainInvRangeR,
          lut.domainInvRangeG,
          lut.domainInvRangeB,
        )
      } else {
        GLES20.glUniform1f(uLutEnabledLoc, 0f)
        GLES20.glUniform1f(uLutIntensityLoc, 0f)
        GLES20.glUniform1f(uLutSizeLoc, 2f)
        GLES20.glUniform1f(uLutColsLoc, 2f)
        GLES20.glUniform2f(uLutTileStepLoc, 0.5f, 1.0f)
        GLES20.glUniform2f(uLutSampleScaleLoc, 0.25f, 0.5f)
        GLES20.glUniform2f(uLutHalfTexelLoc, 0.125f, 0.25f)
        GLES20.glUniform3f(uLutDomainMinLoc, 0f, 0f, 0f)
        GLES20.glUniform3f(uLutDomainInvRangeLoc, 1f, 1f, 1f)
      }

      if (!profile.isIdentity) {
        GLES20.glUniform1f(uEnabledLoc, 1f)
        val mono = profile.monochrome
        if (mono != null) {
          GLES20.glUniform1f(uMonoEnabledLoc, 1f)
          val (wR, wG, wB) = mono.normalized()
          GLES20.glUniform3f(uMonoWeightsLoc, wR, wG, wB)
        } else {
          GLES20.glUniform1f(uMonoEnabledLoc, 0f)
          GLES20.glUniform3f(uMonoWeightsLoc, 0.2126f, 0.7152f, 0.0722f)
        }
        GLES20.glUniform1f(uContrastLoc, profile.contrast)
        GLES20.glUniform1f(uSaturationLoc, profile.saturation)
        GLES20.glUniform1f(uShadowLiftLoc, profile.shadowLift)
        GLES20.glUniform1f(uHighlightRollOffLoc, profile.highlightRollOff)
        GLES20.glUniform1f(uNoiseAmountLoc, profile.sensorNoiseAmount)
        GLES20.glUniform1f(uChromaNoiseAmountLoc, profile.chromaNoiseAmount)
        GLES20.glUniform1f(uShadowNoiseBoostLoc, profile.shadowNoiseBoost)
        GLES20.glUniform1f(uSharpeningLoc, profile.sharpening)
        val outW = outputSize.width.coerceAtLeast(1)
        val outH = outputSize.height.coerceAtLeast(1)
        val (cellsX, cellsY) =
          SheerToneMath.computePixelGrid(
            width = outW,
            height = outH,
            pixelScale = profile.pixelScale,
          )
        if (profile.pixelScale > 1.01f) {
          GLES20.glUniform2f(uSharpenStepUvLoc, 1.0f / cellsX.toFloat(), 1.0f / cellsY.toFloat())
        } else {
          val sharpenRadiusPx = SheerToneMath.computeSharpenRadiusPixels(outW, outH).toFloat()
          GLES20.glUniform2f(uSharpenStepUvLoc, sharpenRadiusPx / outW.toFloat(), sharpenRadiusPx / outH.toFloat())
        }
        GLES20.glUniform1f(uTemperatureLoc, profile.temperature)
        GLES20.glUniform1f(uTintLoc, profile.tint)
        GLES20.glUniform1f(uVignetteLoc, profile.vignette)
        GLES20.glUniform1f(uBloomLoc, profile.bloom)
        GLES20.glUniform1f(uPixelScaleLoc, profile.pixelScale)
        GLES20.glUniform2f(uPixelCellsLoc, cellsX.toFloat(), cellsY.toFloat())
      } else {
        GLES20.glUniform1f(uEnabledLoc, 0f)
        GLES20.glUniform1f(uMonoEnabledLoc, 0f)
        GLES20.glUniform3f(uMonoWeightsLoc, 0.2126f, 0.7152f, 0.0722f)
        GLES20.glUniform1f(uContrastLoc, 1.0f)
        GLES20.glUniform1f(uSaturationLoc, 1.0f)
        GLES20.glUniform1f(uShadowLiftLoc, 0.0f)
        GLES20.glUniform1f(uHighlightRollOffLoc, 0.0f)
        GLES20.glUniform1f(uNoiseAmountLoc, 0.0f)
        GLES20.glUniform1f(uChromaNoiseAmountLoc, 0.0f)
        GLES20.glUniform1f(uShadowNoiseBoostLoc, 0.0f)
        GLES20.glUniform1f(uSharpeningLoc, 0.0f)
        GLES20.glUniform2f(uSharpenStepUvLoc, 0.0f, 0.0f)
        GLES20.glUniform1f(uTemperatureLoc, 0.0f)
        GLES20.glUniform1f(uTintLoc, 0.0f)
        GLES20.glUniform1f(uVignetteLoc, 0.0f)
        GLES20.glUniform1f(uBloomLoc, 0.0f)
        GLES20.glUniform1f(uPixelScaleLoc, 1.0f)
        GLES20.glUniform2f(
          uPixelCellsLoc,
          outputSize.width.coerceAtLeast(1).toFloat(),
          outputSize.height.coerceAtLeast(1).toFloat(),
        )
      }
      GLES20.glUniform2f(
        uResolutionLoc,
        outputSize.width.coerceAtLeast(1).toFloat(),
        outputSize.height.coerceAtLeast(1).toFloat(),
      )

      quadVerticesBuffer.position(0)
      GLES20.glEnableVertexAttribArray(aPositionLoc)
      GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, quadVerticesBuffer)

      texCoordsBuffer.position(0)
      GLES20.glEnableVertexAttribArray(aTexCoordLoc)
      GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, texCoordsBuffer)

      GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

      GLES20.glDisableVertexAttribArray(aPositionLoc)
      GLES20.glDisableVertexAttribArray(aTexCoordLoc)
      GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
      GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
      GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
      GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

      val display = eglDisplay ?: error("EGLDisplay not initialized")
      if (!EGL14.eglSwapBuffers(display, eglOut)) {
        val err = EGL14.eglGetError()
        error("eglSwapBuffers failed: 0x${Integer.toHexString(err)}")
      }
    } catch (t: Throwable) {
      failAndRelease(t)
    }
  }

  private fun ensureGlInitialized() {
    if (eglContext != EGL14.EGL_NO_CONTEXT && glProgram != 0) return

    val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    if (display == null || display == EGL14.EGL_NO_DISPLAY) {
      error("Unable to get EGL display")
    }
    eglDisplay = display
    val version = IntArray(2)
    if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
      error("Unable to initialize EGL14")
    }

    val configAttribs =
      intArrayOf(
        EGL14.EGL_RENDERABLE_TYPE,
        EGL14.EGL_OPENGL_ES2_BIT,
        EGL14.EGL_RED_SIZE,
        8,
        EGL14.EGL_GREEN_SIZE,
        8,
        EGL14.EGL_BLUE_SIZE,
        8,
        EGL14.EGL_ALPHA_SIZE,
        8,
        EGL14.EGL_SURFACE_TYPE,
        EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
        EGL14.EGL_NONE,
      )
    val configs = arrayOfNulls<EGLConfig>(1)
    val numConfigs = IntArray(1)
    if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
      numConfigs[0] <= 0
    ) {
      error("Unable to choose EGLConfig for OpenGL ES 2.0")
    }
    val chosenConfig = configs[0] ?: error("EGLConfig was null")
    eglConfig = chosenConfig

    val context =
      EGL14.eglCreateContext(
        display,
        chosenConfig,
        EGL14.EGL_NO_CONTEXT,
        intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
        0,
      )
    if (context == null || context == EGL14.EGL_NO_CONTEXT) {
      error("Unable to create OpenGL ES 2.0 EGLContext")
    }
    eglContext = context

    val pbSurface =
      EGL14.eglCreatePbufferSurface(
        display,
        chosenConfig,
        intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE),
        0,
      )
    if (pbSurface == null || pbSurface == EGL14.EGL_NO_SURFACE) {
      error("Unable to create pbuffer EGLSurface")
    }
    pbufferSurface = pbSurface

    makeCurrent(pbSurface)

    glProgram = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
    aPositionLoc = GLES20.glGetAttribLocation(glProgram, "aPosition")
    aTexCoordLoc = GLES20.glGetAttribLocation(glProgram, "aTexCoord")
    uTexMatrixLoc = GLES20.glGetUniformLocation(glProgram, "uTexMatrix")
    uTextureLoc = GLES20.glGetUniformLocation(glProgram, "uTexture")
    uLutTextureLoc = GLES20.glGetUniformLocation(glProgram, "uLutTexture")
    uEnabledLoc = GLES20.glGetUniformLocation(glProgram, "uEnabled")
    uLutEnabledLoc = GLES20.glGetUniformLocation(glProgram, "uLutEnabled")
    uLutIntensityLoc = GLES20.glGetUniformLocation(glProgram, "uLutIntensity")
    uLutSizeLoc = GLES20.glGetUniformLocation(glProgram, "uLutSize")
    uLutColsLoc = GLES20.glGetUniformLocation(glProgram, "uLutCols")
    uLutTileStepLoc = GLES20.glGetUniformLocation(glProgram, "uLutTileStep")
    uLutSampleScaleLoc = GLES20.glGetUniformLocation(glProgram, "uLutSampleScale")
    uLutHalfTexelLoc = GLES20.glGetUniformLocation(glProgram, "uLutHalfTexel")
    uLutDomainMinLoc = GLES20.glGetUniformLocation(glProgram, "uLutDomainMin")
    uLutDomainInvRangeLoc = GLES20.glGetUniformLocation(glProgram, "uLutDomainInvRange")
    uMonoEnabledLoc = GLES20.glGetUniformLocation(glProgram, "uMonoEnabled")
    uMonoWeightsLoc = GLES20.glGetUniformLocation(glProgram, "uMonoWeights")
    uContrastLoc = GLES20.glGetUniformLocation(glProgram, "uContrast")
    uSaturationLoc = GLES20.glGetUniformLocation(glProgram, "uSaturation")
    uShadowLiftLoc = GLES20.glGetUniformLocation(glProgram, "uShadowLift")
    uHighlightRollOffLoc = GLES20.glGetUniformLocation(glProgram, "uHighlightRollOff")
    uNoiseAmountLoc = GLES20.glGetUniformLocation(glProgram, "uNoiseAmount")
    uChromaNoiseAmountLoc = GLES20.glGetUniformLocation(glProgram, "uChromaNoiseAmount")
    uShadowNoiseBoostLoc = GLES20.glGetUniformLocation(glProgram, "uShadowNoiseBoost")
    uSharpeningLoc = GLES20.glGetUniformLocation(glProgram, "uSharpening")
    uSharpenStepUvLoc = GLES20.glGetUniformLocation(glProgram, "uSharpenStepUv")
    uTemperatureLoc = GLES20.glGetUniformLocation(glProgram, "uTemperature")
    uTintLoc = GLES20.glGetUniformLocation(glProgram, "uTint")
    uVignetteLoc = GLES20.glGetUniformLocation(glProgram, "uVignette")
    uBloomLoc = GLES20.glGetUniformLocation(glProgram, "uBloom")
    uPixelScaleLoc = GLES20.glGetUniformLocation(glProgram, "uPixelScale")
    uPixelCellsLoc = GLES20.glGetUniformLocation(glProgram, "uPixelCells")
    uResolutionLoc = GLES20.glGetUniformLocation(glProgram, "uResolution")

    val maxTexParams = IntArray(1)
    GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTexParams, 0)
    maxTextureSize = maxTexParams[0]

    val highpRange = IntArray(2)
    val highpPrecision = IntArray(1)
    val medpRange = IntArray(2)
    val medpPrecision = IntArray(1)
    GLES20.glGetShaderPrecisionFormat(
      GLES20.GL_FRAGMENT_SHADER,
      GLES20.GL_HIGH_FLOAT,
      highpRange,
      0,
      highpPrecision,
      0,
    )
    GLES20.glGetShaderPrecisionFormat(
      GLES20.GL_FRAGMENT_SHADER,
      GLES20.GL_MEDIUM_FLOAT,
      medpRange,
      0,
      medpPrecision,
      0,
    )
    // Only evaluate when GL driver reports real precision info (avoid stubbed 0 values in JVM tests).
    supportsFragmentHighp =
      if (medpPrecision[0] > 0 || highpPrecision[0] > 0) {
        highpPrecision[0] > 0
      } else {
        true
      }

    val textures = IntArray(2)
    GLES20.glGenTextures(2, textures, 0)
    oesTextureId = textures[0]
    lutTextureId = textures[1]

    GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
    GLES20.glTexParameteri(
      GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
      GLES20.GL_TEXTURE_MIN_FILTER,
      GLES20.GL_LINEAR,
    )
    GLES20.glTexParameteri(
      GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
      GLES20.GL_TEXTURE_MAG_FILTER,
      GLES20.GL_LINEAR,
    )
    GLES20.glTexParameteri(
      GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
      GLES20.GL_TEXTURE_WRAP_S,
      GLES20.GL_CLAMP_TO_EDGE,
    )
    GLES20.glTexParameteri(
      GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
      GLES20.GL_TEXTURE_WRAP_T,
      GLES20.GL_CLAMP_TO_EDGE,
    )
    GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, 0)

    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTextureId)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
    val placeholderPixel =
      ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder()).apply {
        put(0)
        put(0)
        put(0)
        put(0xFF.toByte())
        position(0)
      }
    GLES20.glTexImage2D(
      GLES20.GL_TEXTURE_2D,
      0,
      GLES20.GL_RGBA,
      1,
      1,
      0,
      GLES20.GL_RGBA,
      GLES20.GL_UNSIGNED_BYTE,
      placeholderPixel,
    )
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    uploadedLut = null
  }

  private fun makeCurrent(surface: EGLSurface) {
    val display = eglDisplay ?: error("EGLDisplay not initialized")
    val context = eglContext ?: error("EGLContext not initialized")
    if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
      error("eglMakeCurrent failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
    }
  }

  private fun releaseInputResources() {
    runCatching { inputSurfaceTexture?.setOnFrameAvailableListener(null) }
    runCatching { inputSurfaceTexture?.release() }
    runCatching { inputSurface?.release() }
    inputSurfaceTexture = null
    inputSurface = null
  }

  private fun closeOutputResources() {
    val display = eglDisplay
    val outSurface = outputEglSurface
    val pbSurface = pbufferSurface
    if (outSurface != null &&
      outSurface != EGL14.EGL_NO_SURFACE &&
      display != null &&
      display != EGL14.EGL_NO_DISPLAY
    ) {
      if (pbSurface != null &&
        pbSurface != EGL14.EGL_NO_SURFACE &&
        eglContext != null &&
        eglContext != EGL14.EGL_NO_CONTEXT
      ) {
        runCatching { makeCurrent(pbSurface) }
      }
      runCatching { EGL14.eglDestroySurface(display, outSurface) }
    }
    outputEglSurface = EGL14.EGL_NO_SURFACE
    runCatching { currentOutput?.close() }
    currentOutput = null
  }

  private fun releaseGlResources() {
    if (oesTextureId != 0) {
      runCatching { GLES20.glDeleteTextures(1, intArrayOf(oesTextureId), 0) }
      oesTextureId = 0
    }
    if (lutTextureId != 0) {
      runCatching { GLES20.glDeleteTextures(1, intArrayOf(lutTextureId), 0) }
      lutTextureId = 0
    }
    uploadedLut = null
    if (glProgram != 0) {
      runCatching { GLES20.glDeleteProgram(glProgram) }
      glProgram = 0
    }
    val display = eglDisplay
    if (display != null && display != EGL14.EGL_NO_DISPLAY) {
      runCatching {
        EGL14.eglMakeCurrent(
          display,
          EGL14.EGL_NO_SURFACE,
          EGL14.EGL_NO_SURFACE,
          EGL14.EGL_NO_CONTEXT,
        )
      }
      val pbSurface = pbufferSurface
      if (pbSurface != null && pbSurface != EGL14.EGL_NO_SURFACE) {
        runCatching { EGL14.eglDestroySurface(display, pbSurface) }
        pbufferSurface = EGL14.EGL_NO_SURFACE
      }
      val ctx = eglContext
      if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT) {
        runCatching { EGL14.eglDestroyContext(display, ctx) }
        eglContext = EGL14.EGL_NO_CONTEXT
      }
      runCatching { EGL14.eglTerminate(display) }
      eglDisplay = EGL14.EGL_NO_DISPLAY
    }
    eglConfig = null
  }

  private fun createProgram(vertexSource: String, fragmentSource: String): Int {
    val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
    val fragmentShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
    val program = GLES20.glCreateProgram()
    if (program == 0) error("glCreateProgram failed")
    GLES20.glAttachShader(program, vertexShader)
    GLES20.glAttachShader(program, fragmentShader)
    GLES20.glLinkProgram(program)
    val linkStatus = IntArray(1)
    GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
    GLES20.glDeleteShader(vertexShader)
    GLES20.glDeleteShader(fragmentShader)
    if (linkStatus[0] == 0) {
      val log = GLES20.glGetProgramInfoLog(program)
      GLES20.glDeleteProgram(program)
      error("Program link failed: $log")
    }
    return program
  }

  private fun compileShader(type: Int, source: String): Int {
    val shader = GLES20.glCreateShader(type)
    if (shader == 0) error("glCreateShader failed for type=$type")
    GLES20.glShaderSource(shader, source)
    GLES20.glCompileShader(shader)
    val status = IntArray(1)
    GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
    if (status[0] == 0) {
      val log = GLES20.glGetShaderInfoLog(shader)
      GLES20.glDeleteShader(shader)
      error("Shader compile failed: $log")
    }
    return shader
  }

  companion object {
    private val QUAD_VERTICES = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val TEX_COORDS = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)

    private const val VERTEX_SHADER =
      """
      attribute vec4 aPosition;
      attribute vec4 aTexCoord;
      uniform mat4 uTexMatrix;
      varying vec2 vTexCoord;
      void main() {
        gl_Position = aPosition;
        vTexCoord = (uTexMatrix * aTexCoord).xy;
      }
      """

    private const val FRAGMENT_SHADER =
      """
      #extension GL_OES_EGL_image_external : require
      #ifdef GL_FRAGMENT_PRECISION_HIGH
      precision highp float;
      #else
      precision mediump float;
      #endif

      uniform samplerExternalOES uTexture;
      uniform sampler2D uLutTexture;
      uniform float uEnabled;
      uniform float uLutEnabled;
      uniform float uLutIntensity;
      uniform float uLutSize;
      uniform float uLutCols;
      uniform vec2 uLutTileStep;
      uniform vec2 uLutSampleScale;
      uniform vec2 uLutHalfTexel;
      uniform vec3 uLutDomainMin;
      uniform vec3 uLutDomainInvRange;

      uniform float uMonoEnabled;
      uniform vec3 uMonoWeights;
      uniform float uContrast;
      uniform float uSaturation;
      uniform float uShadowLift;
      uniform float uHighlightRollOff;
      uniform float uNoiseAmount;
      uniform float uChromaNoiseAmount;
      uniform float uShadowNoiseBoost;
      uniform float uSharpening;
      uniform vec2 uSharpenStepUv;
      uniform float uTemperature;
      uniform float uTint;
      uniform float uVignette;
      uniform float uBloom;
      uniform float uPixelScale;
      uniform vec2 uPixelCells;
      uniform vec2 uResolution;
      varying vec2 vTexCoord;

      // MIT License, Copyright (c) 2014 David Hoskins — Hash without Sine (4djSRW)
      vec3 hash32Signed(vec2 p) {
        vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
        p3 += dot(p3, p3.yxz + 33.33);
        return fract((p3.xxy + p3.yzz) * p3.zyx) * 2.0 - 1.0;
      }

      float hash12Signed(vec2 p) {
        vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
        p3 += dot(p3, p3.yxz + 33.33);
        return fract((p3.x + p3.y) * p3.z) * 2.0 - 1.0;
      }

      float computeNoiseEnvelope(float luma, float shadowBoost) {
        float midtoneEnv = 0.30 + 0.70 * (1.0 - abs(2.0 * luma - 1.0));
        if (shadowBoost <= 0.0001) return midtoneEnv;
        float inv = 1.0 - luma;
        float shadowEnv = 0.18 + 0.82 * inv * inv;
        return mix(midtoneEnv, shadowEnv, clamp(shadowBoost, 0.0, 1.0));
      }

      float applyToneCurve(float luminance, float contrast, float shadowLift, float highlightRollOff) {
        float y = clamp(luminance, 0.0, 1.0);
        float tone = (y - 0.48) * contrast + 0.48;
        if (tone < 0.20) {
          float under = 0.20 - tone;
          tone = 0.20 - (under / (1.0 + 1.50 * under));
        }
        if (tone > 0.65 && highlightRollOff > 0.0) {
          float over = tone - 0.65;
          tone = 0.65 + (over / (1.0 + highlightRollOff * over));
        }
        if (shadowLift != 0.0) {
          float clamped = clamp(tone, 0.0, 1.0);
          float shadowMask = (1.0 - clamped) * (1.0 - clamped) * min(clamped * 3.0, 1.0);
          tone += shadowLift * shadowMask;
        }
        return clamp(tone, 0.0, 1.0);
      }

      vec2 tileCoordsForSlice(float slice) {
        float row = floor((slice + 0.1) / uLutCols);
        float col = floor(slice - row * uLutCols + 0.5);
        return vec2(col, row);
      }

      vec3 sampleLut3D(vec3 rgb) {
        vec3 norm = clamp((rgb - uLutDomainMin) * uLutDomainInvRange, 0.0, 1.0);
        float maxIndex = uLutSize - 1.0;
        float blueCoord = norm.b * maxIndex;
        float slice0 = floor(blueCoord);
        float slice1 = min(slice0 + 1.0, maxIndex);
        float sliceFrac = blueCoord - slice0;

        vec2 quad0 = tileCoordsForSlice(slice0);
        vec2 quad1 = tileCoordsForSlice(slice1);

        vec2 uv0 = quad0 * uLutTileStep + uLutHalfTexel + norm.rg * uLutSampleScale;
        vec2 uv1 = quad1 * uLutTileStep + uLutHalfTexel + norm.rg * uLutSampleScale;

        vec3 col0 = texture2D(uLutTexture, uv0).rgb;
        vec3 col1 = texture2D(uLutTexture, uv1).rgb;
        return clamp(mix(col0, col1, sliceFrac), 0.0, 1.0);
      }

      float computeVignette(vec2 uv, float strength) {
        if (strength <= 0.0001) return 1.0;
        vec2 n = uv * 2.0 - 1.0;
        float distSq = dot(n, n);
        float edge = clamp((distSq - 0.18) / 1.82, 0.0, 1.0);
        float falloff = edge * edge * (3.0 - 2.0 * edge);
        return clamp(1.0 - strength * 0.78 * falloff, 0.18, 1.0);
      }

      void main() {
        vec2 sampleUv = vTexCoord;
        if (uEnabled > 0.5 && uPixelScale > 1.01) {
          vec2 cellCount = max(vec2(1.0), uPixelCells);
          vec2 cellIndex = clamp(floor(vTexCoord * cellCount), vec2(0.0), cellCount - 1.0);
          sampleUv = (cellIndex + 0.5) / cellCount;
        }
        vec4 src = texture2D(uTexture, sampleUv);
        if (uEnabled < 0.5) {
          gl_FragColor = src;
          return;
        }
        vec3 color = clamp(src.rgb, 0.0, 1.0);

        if (uSharpening > 0.0001) {
          vec2 stepUv = uSharpenStepUv;
          vec3 cL = clamp(texture2D(uTexture, clamp(sampleUv - vec2(stepUv.x, 0.0), 0.0, 1.0)).rgb, 0.0, 1.0);
          vec3 cR = clamp(texture2D(uTexture, clamp(sampleUv + vec2(stepUv.x, 0.0), 0.0, 1.0)).rgb, 0.0, 1.0);
          vec3 cU = clamp(texture2D(uTexture, clamp(sampleUv - vec2(0.0, stepUv.y), 0.0, 1.0)).rgb, 0.0, 1.0);
          vec3 cD = clamp(texture2D(uTexture, clamp(sampleUv + vec2(0.0, stepUv.y), 0.0, 1.0)).rgb, 0.0, 1.0);
          vec3 avgN = 0.25 * (cL + cR + cU + cD);
          vec3 delta = clamp((color - avgN) * (uSharpening * 0.90), -0.18, 0.18);
          color = clamp(color + delta, 0.0, 1.0);
        }

        if (uLutEnabled > 0.5 && uLutIntensity > 0.0) {
          vec3 lutColor = sampleLut3D(color);
          color = clamp(mix(color, lutColor, uLutIntensity), 0.0, 1.0);
        }

        if (abs(uTemperature) >= 0.0001 || abs(uTint) >= 0.0001) {
          color = clamp(vec3(color.r + uTemperature * 0.14, color.g + uTint * 0.10, color.b - uTemperature * 0.14), 0.0, 1.0);
        }

        if (uMonoEnabled > 0.5) {
          float luma = clamp(dot(color, uMonoWeights), 0.0, 1.0);
          float tone = applyToneCurve(luma, uContrast, uShadowLift, uHighlightRollOff);
          if (uBloom > 0.0001) {
            float hiMask = clamp((tone - 0.62) / 0.38, 0.0, 1.0);
            tone = clamp(tone + hiMask * hiMask * uBloom * 0.22, 0.0, 1.0);
          }
          if (uVignette > 0.0001) {
            tone = clamp(tone * computeVignette(vTexCoord, uVignette), 0.0, 1.0);
          }
          if (uNoiseAmount > 0.0) {
            float noiseEnv = computeNoiseEnvelope(tone, uShadowNoiseBoost);
            float guard = min(tone * 8.0, 1.0) * min((1.0 - tone) * 8.0, 1.0);
            vec2 pixelCoord = floor(vTexCoord * uResolution) + 0.5;
            tone = clamp(tone + hash12Signed(pixelCoord) * uNoiseAmount * noiseEnv * guard, 0.0, 1.0);
          }
          gl_FragColor = vec4(tone, tone, tone, src.a);
          return;
        }

        if (abs(uSaturation - 1.0) >= 0.0001) {
          float satLuma = clamp(dot(color, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
          color = clamp(mix(vec3(satLuma), color, uSaturation), 0.0, 1.0);
        }

        if (abs(uContrast - 1.0) >= 0.0001 || abs(uShadowLift) >= 0.0001 || abs(uHighlightRollOff) >= 0.0001) {
          float luma = clamp(dot(color, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
          float targetLuma = applyToneCurve(luma, uContrast, uShadowLift, uHighlightRollOff);
          if (luma > 0.0005) {
            color = clamp(color * (targetLuma / luma), 0.0, 1.0);
          } else {
            color = vec3(targetLuma);
          }
        }

        if (uBloom > 0.0001) {
          float hiLuma = clamp(dot(color, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
          float hiMask = clamp((hiLuma - 0.62) / 0.38, 0.0, 1.0);
          float lift = hiMask * hiMask * uBloom * 0.22;
          color = clamp(color + vec3(lift * 1.08, lift * 0.98, lift * 0.86), 0.0, 1.0);
        }

        if (uVignette > 0.0001) {
          color = clamp(color * computeVignette(vTexCoord, uVignette), 0.0, 1.0);
        }

        if (uNoiseAmount > 0.0 || uChromaNoiseAmount > 0.0) {
          float luma = clamp(dot(color, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
          float guard = min(luma * 8.0, 1.0) * min((1.0 - luma) * 8.0, 1.0);
          vec2 pixelCoord = floor(vTexCoord * uResolution) + 0.5;
          if (uChromaNoiseAmount > 0.0) {
            vec3 h3 = hash32Signed(pixelCoord);
            float lumaNoise = (uNoiseAmount > 0.0)
              ? h3.x * uNoiseAmount * computeNoiseEnvelope(luma, uShadowNoiseBoost) * guard
              : 0.0;
            float inv = 1.0 - luma;
            float chromaAmp = uChromaNoiseAmount * (0.28 + 0.72 * inv * inv) * guard;
            float dR = h3.y * chromaAmp;
            float dB = h3.z * chromaAmp;
            float dG = -0.35 * (dR + dB);
            color = clamp(color + vec3(lumaNoise + dR, lumaNoise + dG, lumaNoise + dB), 0.0, 1.0);
          } else {
            float lumaNoise = hash12Signed(pixelCoord) * uNoiseAmount * computeNoiseEnvelope(luma, uShadowNoiseBoost) * guard;
            color = clamp(color + vec3(lumaNoise), 0.0, 1.0);
          }
        }

        gl_FragColor = vec4(color, src.a);
      }
      """
  }
}
