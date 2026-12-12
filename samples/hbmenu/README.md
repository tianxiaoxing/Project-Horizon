# HNR hbmenu 移植

基于 [nx-hbmenu 3.6.1](https://github.com/switchbrew/nx-hbmenu/tree/fd26270a4e4b6994886a57b0738d98229ab4094e)。`upstream-menu.inc` 取自 `common/menu.c` 的条目绘制、波浪、A 键处理与条目启动分派。`upstream-input.inc` 取自 `nx_main/main.c` 的方向选择分支。`invalid.rgb` 和 `logo.rgba` 使用同一版本的默认图标与浅色标志，上游 ISC 授权随包分发。

`Build-HbMenu.ps1` 将这些代码与 HNR 平台入口链接成位置无关的 ARM64 NRO。每次导航由 HNR 客体执行器运行一次菜单更新，X2 指向本次菜单专用的读写区。客体绘制 1280 × 720 RGBA 帧，输出文字的位置、颜色、尺寸及要启动的条目。Android 提供目录、NRO 图标、系统字体、触控和手柄事件，并在客体正常退出后恢复焦点。该入口不使用 Switch applet、HID 共享内存或 nvdrv。上游发布的未修改 NRO 继续作为独立兼容性探针。

口袋迷宫使用普通 NRO 启动路径。HNR 的 `svc 0x7f05` 让客体挂起等待按键，收到输入后从原 PC 继续。等待不消耗 CPU 执行时间，取消会话会唤醒等待。
