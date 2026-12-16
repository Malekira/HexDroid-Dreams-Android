/* HexDreams IRC — GPL-3.0-or-later. */
package com.boxlabs.hexdroid

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

internal fun prepareAccountPhoto(context: Context,uri: Uri): Bitmap {
    val stream=context.contentResolver.openInputStream(uri) ?: throw PhotoAccountError("No se pudo abrir la imagen.")
    val bytes=stream.use { readAvatarBytes(it,-1,5*1024*1024) }
    return decodeAccountPhoto(bytes)
}
internal fun decodeAccountPhoto(bytes: ByteArray): Bitmap {
    if (bytes.size>5*1024*1024) throw PhotoAccountError("La imagen debe ocupar menos de 5 MB.")
    val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
    BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
    if (bounds.outWidth<=0 || bounds.outHeight<=0 || bounds.outWidth.toLong()*bounds.outHeight>32_000_000 ||
        bounds.outMimeType !in setOf("image/png","image/jpeg","image/webp","image/gif"))
        throw PhotoAccountError("Elegí una imagen PNG, JPEG, WebP o GIF de hasta 32 millones de píxeles.")
    var sample=1
    while ((bounds.outWidth.toLong()/sample)*(bounds.outHeight/sample)>8_000_000 ||
        maxOf(bounds.outWidth,bounds.outHeight)/sample>4096) sample*=2
    val image=BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply { inSampleSize=sample })
        ?: throw PhotoAccountError("No se pudo decodificar la imagen.")
    val orientation=runCatching { ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
        ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL) }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix=Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f,1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f,-1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f);matrix.postScale(-1f,1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f);matrix.postScale(-1f,1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
    }
    if (matrix.isIdentity) return image
    return Bitmap.createBitmap(image,0,0,image.width,image.height,matrix,true).also { if (it!==image) image.recycle() }
}
internal fun encodeAccountPhoto(bitmap: Bitmap,zoom: Float,x: Float,y: Float): ByteArray {
    val rect=photoCropRect(bitmap.width,bitmap.height,zoom,x,y)
    val crop=Bitmap.createBitmap(bitmap,rect.left,rect.top,rect.side,rect.side)
    val scaled=Bitmap.createScaledBitmap(crop,512,512,true)
    return try {
        val out=ByteArrayOutputStream()
        check(scaled.compress(Bitmap.CompressFormat.PNG,100,out))
        out.toByteArray().also { if (it.size>5*1024*1024) throw PhotoAccountError("La imagen preparada supera 5 MB.") }
    } finally {
        if (scaled!==bitmap) scaled.recycle()
        if (crop!==bitmap && crop!==scaled) crop.recycle()
    }
}
