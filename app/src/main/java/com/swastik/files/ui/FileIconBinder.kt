package com.swastik.files.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.widget.ImageView
import androidx.core.content.ContextCompat
import com.swastik.files.R
import com.swastik.files.core.FileCategory

object FileIconBinder {
    fun styleFor(isDirectory: Boolean, category: FileCategory): Pair<Int, Int> {
        if (isDirectory) return R.drawable.ic_folder to R.color.cat_folder
        return when (category) {
            FileCategory.IMAGES -> R.drawable.ic_image to R.color.cat_image
            FileCategory.VIDEOS -> R.drawable.ic_video to R.color.cat_video
            FileCategory.AUDIO -> R.drawable.ic_audio to R.color.cat_audio
            FileCategory.DOCUMENTS -> R.drawable.ic_document to R.color.cat_doc
            FileCategory.ARCHIVES -> R.drawable.ic_archive to R.color.cat_archive
            FileCategory.APKS -> R.drawable.ic_apk to R.color.cat_apk
            FileCategory.OTHER -> R.drawable.ic_file to R.color.files_on_surface_variant
        }
    }

    fun bind(
        context: Context,
        iconView: ImageView,
        badgeView: View?,
        isDirectory: Boolean,
        category: FileCategory,
    ) {
        val (iconRes, colorRes) = styleFor(isDirectory, category)
        val tint = ContextCompat.getColor(context, colorRes)
        iconView.setImageResource(iconRes)
        iconView.imageTintList = ColorStateList.valueOf(tint)
        badgeView?.backgroundTintList = ColorStateList.valueOf(
            (tint and 0x00FFFFFF) or 0x1E000000,
        )
    }
}
