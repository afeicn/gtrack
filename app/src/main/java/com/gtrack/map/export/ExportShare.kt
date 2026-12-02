package com.gtrack.map.export

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.gtrack.map.R
import com.gtrack.map.ui.setGtrackSurface
import com.gtrack.map.ui.showGtrackDialog
import com.gtrack.map.ui.showGtrackMessage
import java.io.File
import java.lang.ref.WeakReference

object ExportShare {
    private const val REQUEST_CREATE_DOCUMENT = 4311
    private const val REQUEST_GALLERY_PERMISSION = 4312
    private var pendingDocumentFile: File? = null
    private var pendingGalleryFile: File? = null
    private var pendingGalleryActivity = WeakReference<Activity>(null)

    fun showActions(activity: Activity, file: File, mimeType: String) {
        val actions = if (mimeType == "image/png") {
            arrayOf("分享", "存到相册", "存到手机文件")
        } else {
            arrayOf("分享", "存到手机文件")
        }
        MaterialAlertDialogBuilder(activity, R.style.ThemeOverlay_Gtrack_AlertDialog)
            .setGtrackSurface()
            .setTitle("导出已就绪")
            .setItems(actions) { _, which ->
                when {
                    which == 0 -> share(activity, file, mimeType)
                    mimeType == "image/png" && which == 1 -> saveToGallery(activity, file)
                    else -> saveToDownloads(activity, file, mimeType)
                }
            }
            .setNegativeButton("取消", null)
            .showGtrackDialog()
    }

    fun share(context: Context, file: File, mimeType: String) {
        val uri = FileProvider.getUriForFile(context, "com.gtrack.map.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "分享导出文件"))
    }

    private fun saveToGallery(activity: Activity, file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Gtrack/")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            var uri: Uri? = null
            try {
                uri = activity.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("无法创建相册文件")
                activity.contentResolver.openOutputStream(uri)?.use { output ->
                    file.inputStream().use { it.copyTo(output) }
                } ?: error("无法写入相册文件")
                activity.contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }, null, null)
                message(activity, "已保存到 Pictures/Gtrack/${file.name}")
            } catch (error: Exception) {
                uri?.let { activity.contentResolver.delete(it, null, null) }
                message(activity, "保存相册失败：${error.message ?: "请重试"}")
            }
            return
        }

        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED) {
            pendingGalleryFile = file
            pendingGalleryActivity = WeakReference(activity)
            ActivityCompat.requestPermissions(activity, arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_GALLERY_PERMISSION)
            return
        }
        saveLegacyGallery(activity, file)
    }

    private fun saveLegacyGallery(activity: Activity, file: File) {
        try {
            val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Gtrack")
            check(directory.exists() || directory.mkdirs()) { "无法创建图片目录" }
            val destination = File(directory, file.name)
            file.copyTo(destination, overwrite = true)
            MediaScannerConnection.scanFile(activity, arrayOf(destination.absolutePath), arrayOf("image/png"), null)
            message(activity, "已保存到 Pictures/Gtrack/${file.name}")
        } catch (error: Exception) {
            message(activity, "保存相册失败：${error.message ?: "请重试"}")
        }
    }

    private fun saveToDownloads(activity: Activity, file: File, mimeType: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Gtrack/")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            var uri: Uri? = null
            try {
                uri = activity.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("无法创建 Downloads 文件")
                activity.contentResolver.openOutputStream(uri)?.use { output ->
                    file.inputStream().use { it.copyTo(output) }
                } ?: error("无法写入 Downloads 文件")
                activity.contentResolver.update(uri, ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }, null, null)
                message(activity, "已保存到 Download/Gtrack/${file.name}")
                return
            } catch (_: Exception) {
                uri?.let { activity.contentResolver.delete(it, null, null) }
            }
        }
        startCreateDocument(activity, file, mimeType)
    }

    private fun startCreateDocument(activity: Activity, file: File, mimeType: String) {
        try {
            pendingDocumentFile = file
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = mimeType
                putExtra(Intent.EXTRA_TITLE, file.name)
            }
            activity.startActivityForResult(intent, REQUEST_CREATE_DOCUMENT)
        } catch (error: Exception) {
            pendingDocumentFile = null
            message(activity, "无法打开文件保存器：${error.message ?: "请重试"}")
        }
    }

    fun onActivityResult(activity: Activity, requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_CREATE_DOCUMENT) return false
        val source = pendingDocumentFile
        pendingDocumentFile = null
        val destination = data?.data
        if (resultCode != Activity.RESULT_OK || source == null || destination == null) return true
        try {
            activity.contentResolver.openOutputStream(destination, "wt")?.use { output ->
                source.inputStream().use { it.copyTo(output) }
            } ?: error("无法写入所选位置")
            message(activity, "已保存文件：${source.name}")
        } catch (error: Exception) {
            message(activity, "保存文件失败：${error.message ?: "请重试"}")
        }
        return true
    }

    fun onRequestPermissionsResult(activity: Activity, requestCode: Int, grantResults: IntArray): Boolean {
        if (requestCode != REQUEST_GALLERY_PERMISSION) return false
        val file = pendingGalleryFile
        val requestActivity = pendingGalleryActivity.get()
        pendingGalleryFile = null
        pendingGalleryActivity.clear()
        if (requestActivity !== activity || file == null) return true
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) saveLegacyGallery(activity, file)
        else message(activity, "需要存储权限才能保存到相册")
        return true
    }

    private fun message(activity: Activity, text: String) {
        val root = activity.findViewById<View>(android.R.id.content) ?: activity.window.decorView
        root.showGtrackMessage(text)
    }
}
