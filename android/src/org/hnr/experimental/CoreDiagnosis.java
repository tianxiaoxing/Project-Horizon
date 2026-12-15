// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.regex.*;

/** Extract only known statuses from this session's private core log. */
final class CoreDiagnosis {
    private static final Pattern STATUS=Pattern.compile("Load\\(\\) failed with status (\\d{1,6})\\b");
    private static final Pattern VERSION=Pattern.compile("CLI paired content verified [^\\n]{0,180}display=([0-9.]{1,24})\\b");
    private static final Pattern VULKAN=Pattern.compile("VK_ERROR_[A-Z_0-9]{1,60}\\b");

    static String read(File system,long start) {
        File file=new File(system,"suyu/log/suyu_log.txt");
        if(!file.isFile() || file.lastModified()<start) return "";
        try(RandomAccessFile in=new RandomAccessFile(file,"r")) {
            int size=(int)Math.min(in.length(),128*1024);
            in.seek(in.length()-size);
            byte[] data=new byte[size];
            in.readFully(data);
            return extract(new String(data,StandardCharsets.UTF_8));
        } catch(IOException | SecurityException e) { return " · 核心记录不可读"; }
    }

    static String extract(String text) {
        StringBuilder out=new StringBuilder();
        Matcher version=VERSION.matcher(text);
        if(version.find()) out.append(" · 已配对更新 ").append(version.group(1));
        if(text.contains("CLI explicit content rejected")) out.append(" · 更新配对被拒绝");
        if(text.contains("requires a usable NCA header key")) out.append(" · 核心未读到可用的 NCA 头密钥");
        if(text.contains("Unable to read base RomFS")) out.append(" · 基础 RomFS 读取警告");
        if(text.contains("Failed to load ROM (Error 32)")) out.append(" · 进程元数据初始化失败 (32)");
        if(text.contains("SetupForApplicationProcess: CreateGPU")) out.append(" · 已进入 GPU 初始化");
        if(text.contains("Adreno driver supports BCn textures natively")) out.append(" · 核心检测到原生 BCn");
        else if(text.contains("BCn patch failed!")) out.append(" · 核心报告 BCn 兼容处理失败");
        else if(text.contains("Adreno driver does not support BCn texture patching"))
            out.append(" · 驱动不支持核心的 BCn 兼容路径");
        if(text.contains("Unimplemented BCn decompression")) out.append(" · 核心缺少所需的 BCn 解码");
        Matcher gpu=VULKAN.matcher(text);
        if(gpu.find()) out.append(" · ").append(gpu.group());
        Matcher status=STATUS.matcher(text);
        if(status.find()) out.append(" · 核心返回 ").append(status.group(1));
        return out.toString();
    }

    static String category(String message) {
        if(message==null) return "无返回信息";
        if(message.contains("0x0023F802")) return "游戏资源完整性校验失败（0x0023F802）";
        if(message.contains("更新票据")) return "更新包应通过本体的带更新入口加载";
        if(message.contains("XCZ")) return "尚不支持 XCZ 卡带";
        if(message.contains("空间不足")) return "缓存空间不足";
        if(message.contains("NCZ") || message.contains("NSZ")) return "NSZ 解压或内容校验失败";
        if(message.contains("分卷")) return "请选择完整游戏文件，分卷无法直接运行";
        if(message.contains("压缩游戏") || message.contains("压缩包")) return "请检查压缩格式";
        if(message.contains("文件为空")) return "文件为空，检查本地下载";
        if(message.contains("文件头")) return "文件头无法识别或不完整";
        if(message.contains("NRO")) return "NRO 文件或大小不受支持";
        if(message.contains("qlaunch")) return "未识别 qlaunch 固件";
        if(message.contains("ARM64")) return "ARM64 运行环境不可用";
        if(message.contains("prod.keys") || message.contains("头密钥")) return "检查本机密钥配置";
        if(message.contains("运行资料") || message.contains("title.keys")) return "本机配置不可用";
        if(message.startsWith("HNR 本机 Vulkan")) return "本机游戏进程未完成，请核对最近的运行阶段和异常代码";
        if(message.contains("Vulkan")) return "Vulkan 检查未通过";
        if(message.contains("权限") || message.contains("读取")) return "文档读取失败或授权失效";
        if(message.contains("更新")) return "更新包错误";
        if(message.contains("截断") || message.contains("损坏")) return "文件不完整或格式不符";
        if(message.contains("取消")) return "取消载入";
        if(message.contains("超时") || message.contains("未响应")) return "核心超时或未响应";
        if(message.contains("显示") || message.contains("画面")) return "检查显示窗口和帧输出";
        return "未能完成当前步骤";
    }
}
