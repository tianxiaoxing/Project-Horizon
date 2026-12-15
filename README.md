# Horizon Native Runtime

**[Project Horizon](https://github.com/tianxiaoxing/Project-Horizon) 的 Android 实验支线** · HNR 0.40-test

HNR 把游戏库、玩家资料、虚拟手柄和本机 Vulkan 运行环境放在同一个 Android 应用里。主线的桌面与多平台启动器继续在 [main](https://github.com/tianxiaoxing/Project-Horizon/tree/main) 维护。HNR 可独立安装，目前尚未并入主线。

[下载 0.40-test](https://github.com/tianxiaoxing/Project-Horizon/releases/download/hnr-v0.40-test/HNR-0.40-test.apk) · [本版说明](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/hnr-v0.40-test) · [逐版更新](CHANGELOG.md) · [历史安装包](https://github.com/tianxiaoxing/Project-Horizon/releases/tag/hnr-archive-0.1-0.39) · [校验值](docs/SHA256SUMS.txt)

## 开始使用

1. 在 Android 设备上安装测试包。完整游戏路径主要在 ARM64 设备上验证，性能基准为骁龙 8 Gen 3、Adreno 750。
2. 在桌面添加游戏目录。部分程序需要本地配置与固件。请只使用有权使用的程序和配套文件，保管好个人数据。
3. 选择游戏后点按封面启动。通过屏幕手柄或实体手柄操作。长按封面可查看兼容选项、校验文件或用匹配的副本另存修复。
4. 在本机 Vulkan 模式下，通过暂停菜单切后台或退出。系统可能回收后台进程，请及时在游戏内存档。出错时可复制报告，分享前先检查隐私。

## 目前可以做到什么

| 功能 | 当前范围 |
| --- | --- |
| 自制程序 | 支持已验证的 NRO、原版 hbmenu 和部分 libnx 服务 |
| 游戏启动 | 支持本地 XCI 和 NSP。具体兼容性取决于内容、配置和设备 |
| 图形与音频 | 本机路径基于 Kenji-NX，集成 HNR 图形处理与 Android Vulkan、AAudio。兼容路径使用 suyu |
| 图形研究 | 部分 NVN 调用可单独验证。完整游戏继续依赖运行库。应用不会替换 Android 系统 |
| 网盘 | 内置百度、夸克入口。可用性受账号和服务端限制影响 |

## 实测与限制

OPPO Pad 3 Pro 在《王国之泪》开场地下区域以 720p 关闭插帧，连续跳跃与攻击的 35 秒样本平均显示 29.43 FPS。首次遇到新场景仍可能出现秒级停顿。读档、后台恢复和快速转向都可能降低帧率。详见 [0.40 测试记录](docs/HNR-0.40-test.md)。

本次整理了 0.1 至 0.40-test 共 42 个 Android 版本。公开包移除私用素材，部分历史截图和内部文档中的菜单、声音或预装程序与下载包有差异。旧版仅作开发记录，日常测试建议从本页最新版开始。

## 源码与许可

查看 [构建输入与归档说明](docs/ARCHIVE.md)、[HNR 许可](LICENSE) 和 [第三方组件声明](android/COMPAT-NOTICE.txt)。HNR 自有代码采用 MIT，第三方组件和修改保留各自许可。请勿在公开问题中上传密钥、固件、游戏、账号信息或个人存档。

[Project Horizon 主页](https://github.com/tianxiaoxing/Project-Horizon) · [问题反馈](https://github.com/tianxiaoxing/Project-Horizon/issues)
