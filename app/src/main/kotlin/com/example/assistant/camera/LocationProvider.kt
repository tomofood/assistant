package com.example.assistant.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 经纬度水印的定位：只用系统 [LocationManager]。
 *
 * 本机（HUAWEI E-AL00 / Android 10）没有 Google Play Services，FusedLocation 不可用，
 * 因此 GPS_PROVIDER 优先、NETWORK_PROVIDER 兜底；先取 5 分钟内的缓存，再等一次新定位。
 * 拿不到就返回 null，水印隐藏经纬度行，不显示假坐标。
 */
class LocationProvider(
  private val context: Context,
) {
  fun hasPermission(): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
      PackageManager.PERMISSION_GRANTED ||
      ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

  suspend fun current(): GeoPoint? =
    withContext(Dispatchers.Main) {
      if (!hasPermission()) return@withContext null
      val manager = context.getSystemService(LocationManager::class.java) ?: return@withContext null

      val cached = latestKnown(manager)
      if (cached != null && System.currentTimeMillis() - cached.time <= CACHE_MILLIS) {
        return@withContext cached.toGeoPoint()
      }
      val fresh = withTimeoutOrNull(TIMEOUT_MILLIS) { awaitFix(manager) }
      (fresh ?: cached)?.toGeoPoint()
    }

  // 权限在 [current] 入口统一校验；这里再包一层 runCatching，覆盖「调用途中被用户撤销」的 SecurityException。
  // Lint 的 MissingPermission 不认识 runCatching，按已知安全路径抑制。
  @SuppressLint("MissingPermission")
  private fun latestKnown(manager: LocationManager): Location? =
    listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
      .mapNotNull { provider ->
        runCatching {
            if (manager.isProviderEnabled(provider)) manager.getLastKnownLocation(provider) else null
          }
          .getOrNull()
      }
      .maxByOrNull { it.time }

  // 同上：入口已校验权限，requestLocationUpdates 的 SecurityException 由 runCatching 兜底。
  @SuppressLint("MissingPermission")
  private suspend fun awaitFix(manager: LocationManager): Location? =
    suspendCancellableCoroutine { continuation ->
      val providers =
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter { provider ->
          runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
        }
      if (providers.isEmpty()) {
        continuation.resume(null)
        return@suspendCancellableCoroutine
      }
      val listener =
        object : LocationListener {
          override fun onLocationChanged(location: Location) {
            runCatching { manager.removeUpdates(this) }
            if (continuation.isActive) continuation.resume(location)
          }

          override fun onProviderEnabled(provider: String) = Unit

          override fun onProviderDisabled(provider: String) = Unit

          @Deprecated("Deprecated in API 29")
          override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
      val requested =
        runCatching {
            providers.forEach { provider ->
              manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
            }
            true
          }
          .getOrDefault(false)
      if (!requested && continuation.isActive) {
        continuation.resume(null)
      }
      continuation.invokeOnCancellation { runCatching { manager.removeUpdates(listener) } }
    }

  private fun Location.toGeoPoint(): GeoPoint = GeoPoint(latitude, longitude)

  private companion object {
    const val CACHE_MILLIS = 5 * 60 * 1000L
    const val TIMEOUT_MILLIS = 10_000L
  }
}
