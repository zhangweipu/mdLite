package com.example.mviapp.core.clipboard

import android.content.ClipboardManager
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** 剪贴板文本读取契约，便于 ViewModel 在 JVM 单测中替换 */
interface ClipboardReader {
    fun readText(): String?
}

/** 基于系统剪贴板服务的实现 */
@Singleton
class AndroidClipboardReader @Inject constructor(
    @ApplicationContext private val context: Context,
) : ClipboardReader {
    override fun readText(): String? {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return null
        val clip = clipboard.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).text?.toString()?.trim()
    }
}
