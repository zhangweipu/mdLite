package com.example.mviapp.core.ui

import android.webkit.WebSettings

/**
 * 关闭 `file://` 页面跨域读取其它本地文件的能力。
 *
 * 这两个开关在 Android 10 以下默认为 true；API 30 起被废弃并改为默认 false，
 * 但本应用 minSdk 24，必须在运行时显式关掉。三个 WebView 都需要同样的设置，
 * 因此把「有意的弃用调用」集中到这一处并统一抑制警告。
 */
@Suppress("DEPRECATION")
fun WebSettings.disableFileUrlCrossOriginAccess() {
    allowFileAccessFromFileURLs = false
    allowUniversalAccessFromFileURLs = false
}
