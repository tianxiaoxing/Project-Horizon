package org.hnr.experimental

import android.content.Context
import android.net.Uri

internal object HnrPlatform {
    const val available = true

    fun configure(context: Context, uri: Uri, name: String): String {
        val system = RetailContent.system(context)
        check(system.isDirectory || system.mkdirs()) { "无法创建 HNR 运行目录" }
        return requireNotNull(context.contentResolver.openInputStream(uri)) { "无法读取所选文件" }.use { stream ->
            when (name.lowercase()) {
                RetailKeys.PROD, RetailKeys.TITLE -> {
                    RetailKeys.install(system, name.lowercase(), stream)
                    "HNR 已导入 $name"
                }
                else -> {
                    require(name.endsWith(".zip", true)) { "请选择本机的运行配置或固件 ZIP" }
                    val count = RetailFirmware.install(system, stream) {}
                    "HNR 固件已安装 · $count 项"
                }
            }
        }
    }
}
