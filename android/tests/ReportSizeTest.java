// SPDX-License-Identifier: MIT
package org.hnr.experimental;

/** A long session must remain diagnosable after the regular journal rolls. */
public final class ReportSizeTest {
    public static void main(String[] args) {
        String boot="00:01  桌面启动 · HNR test\n内存\n固件\nGPU\n";
        String session="01:01  ▶ 游戏会话 · 完整 XCI\n02:02  程序 v1\n";
        String frames="00:10  Vulkan 已提交 500\n".repeat(280);
        String log="00:00  桌面启动 · HNR old\n"+boot+session+frames+
                "01:30  首个非纯色画面已提交\n";
        for(int i=0;i<40;i++) log=RunReport.compact(log+frames);
        String last="02:00  ■ 返回桌面 · 正常退出\n";
        String data=RunReport.compact(log+last);
        if(data.length()>24000 || !data.startsWith(boot+session) ||
                !data.contains("首个非纯色画面") || !data.endsWith(last))
            throw new AssertionError("Lost device, game, first frame or exit after journal rollover");
        String next=RunReport.copyText(RunReport.compact(data+frames+session+"file:///data/test/private\n结束\n"));
        if(next.contains("private") || !next.contains("HNR test") || !next.endsWith("结束"))
            throw new AssertionError("Incomplete or unfiltered next session");
        System.out.println("Report rollover, latest startup and redaction OK");
    }
}
