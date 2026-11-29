package com.pindou.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 从系统相册（PhotoPicker / SAF 返回的 uri）读一张图，按最长边下采样到 [maxDim]。
 *
 * 为什么不用 BitmapFactory.decodeStream 直接读：相机原图动辄 4000px 长，整张解码要几十 MB，
 * 手机上会 OOM。先读 bounds 算 inSampleSize，再按比例缩到目标尺寸。
 *
 * 色板页的"从照片取色"与编辑器的"垫底图描图"共用这一个实现。
 */
internal fun loadPickBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val longSide = max(bounds.outWidth, bounds.outHeight)
    if (longSide <= 0) return@runCatching null
    var sample = 1
    while (longSide / sample > maxDim * 2) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val decoded = context.contentResolver.openInputStream(uri)
        ?.use { BitmapFactory.decodeStream(it, null, opts) }
        ?: return@runCatching null
    val decodedLong = max(decoded.width, decoded.height)
    if (decodedLong <= maxDim) return@runCatching decoded
    val ratio = maxDim.toFloat() / decodedLong
    val outW = max(1, (decoded.width * ratio).roundToInt())
    val outH = max(1, (decoded.height * ratio).roundToInt())
    val scaled = Bitmap.createScaledBitmap(decoded, outW, outH, true)
    if (scaled !== decoded) decoded.recycle()
    scaled
}.getOrNull()
