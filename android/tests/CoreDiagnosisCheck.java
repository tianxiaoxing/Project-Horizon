// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import java.nio.file.Files;
import java.nio.file.Path;

public final class CoreDiagnosisCheck {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("hnr-diagnosis");
        Path log = root.resolve("suyu/log/suyu_log.txt");
        try {
            Files.createDirectories(log.getParent());
            Files.writeString(log, "CLI explicit content rejected\n" + "x".repeat(131072)
                    + "\nCLI paired content verified /private/game display=1.1.0\n"
                    + "header_key = fixture\nUnable to read base RomFS\n"
                    + "SetupForApplicationProcess: CreateGPU\nVK_ERROR_INCOMPATIBLE_DRIVER\n"
                    + "Load() failed with status 5\n");
            long modified = Files.getLastModifiedTime(log).toMillis();
            if (!CoreDiagnosis.read(root.toFile(), modified + 1).isEmpty())
                throw new AssertionError("Previous session included");
            String report = CoreDiagnosis.read(root.toFile(), modified);
            if (!report.equals(" · 已配对更新 1.1.0 · 基础 RomFS 读取警告 · 已进入 GPU 初始化"
                    + " · VK_ERROR_INCOMPATIBLE_DRIVER · 核心返回 5"))
                throw new AssertionError("Expected only approved events from log tail");
            if (!CoreDiagnosis.extract("file=/private/game header_key=fixture").isEmpty())
                throw new AssertionError("Unexpected raw data");
            if (!CoreDiagnosis.extract("BCn patch failed! /private/secret.key\\nUnimplemented BCn decompression 2")
                    .equals(" · 核心报告 BCn 兼容处理失败 · 核心缺少所需的 BCn 解码"))
                throw new AssertionError("Texture diagnostics");
            System.out.println("PASS diagnosis session, tail limit and status allowlist");
        } finally {
            Files.deleteIfExists(log);
            Files.deleteIfExists(log.getParent());
            Files.deleteIfExists(log.getParent().getParent());
            Files.deleteIfExists(root);
        }
    }
}
