# MacLink 功能冻结与本地验收

状态：候选版本，尚未完成本轮编译或真机验收。分支 feature/maclink-retina。冻结新增功能，仅接受编译、回归和稳定性修复。不合并 main/develop，不发布 APK。CI 保持 workflow_dispatch，不触发构建。

## 本地构建（已有开发环境）

```bash
git fetch origin
git switch feature/maclink-retina
git pull --ff-only
git submodule update --init --recursive
git rev-parse HEAD
bash scripts/test-hp.sh
bash scripts/test-input.sh
bash scripts/build-native-client.sh
source scripts/env.sh
adb install -r android/native-app/build/outputs/apk/debug/native-app-debug.apk
```

任何命令失败先停止，保留完整错误和 commit SHA。签名不一致时不要直接卸载，先确认凭据和配置备份需求。APK 路径 android/native-app/build/outputs/apk/debug/native-app-debug.apk。

## 验收矩阵（全部待执行）

| 编号 | 场景 | 通过条件 |
|---|---|---|
| 01 | HPSS 默认 1920×1080 60Hz | 首帧、鼠标、键盘、声音正常 |
| 02 | 1920×1280 60Hz | 记录协商尺寸、接收帧率、提交帧率、音频卡顿 |
| 03 | 2880×1920 60Hz Retina | 验证 B 像素/逻辑模式，Mac 逻辑尺寸与 Pad 原始 PNG 清晰度 |
| 04 | 相同分辨率 30/60/120Hz | 分别记录请求与实际指标，不将请求当作协商结果 |
| 05 | 同一尺寸三种缓存预设 | 各运行至少 5 分钟，记录队列等待、丢包、underrun、交互延迟 |
| 06 | 高分辨率持续播放 | 30 分钟无异常退出，记录温度、卡顿、重协商及重连次数 |
| 07 | 网络短暂中断与恢复 | 无需重新输入密码，恢复画面与声音，无重复播放 |
| 08 | 前后台、锁屏、旋转 | 恢复连接及输入，无遮挡或卡死 |
| 09 | 音量、静音、缓存设置 | 音量即时生效，缓存下次连接生效，重启后设置保留 |
| 10 | 工具栏与 HUD 隐藏 | 可分别隐藏，沉浸模式可恢复工具栏 |
| 11 | 设备列表、发现、编辑 | 保存、删除、发现、手动连接正常 |
| 12 | Standard 与 Compatibility | 分别验证基本连接、输入及剪贴板，不要求 HPSS 音频 |
| 13 | 触控板、直触、实体键鼠 | 点击、拖拽、滚动、快捷键、缩放正常 |
| 14 | 截图 | PNG 尺寸正确，不将最新条带合成视为同步完整帧 |

## 记录模板

- commit SHA / APK SHA256 / Mac 和 Pad 系统版本：
- 请求分辨率、Hz、Retina / 协商尺寸 / Pad 屏幕刷新率：
- 缓存预设 / 视频接收 FPS / Surface 提交 FPS：
- 视频排队等待 / 音频 ingress drops / PCM drops / underruns：
- 音频设备待播放时间 / 重协商与重连次数：
- 测试时长 / 温度 / 主观卡顿与输入延迟：
- 结果：通过、失败或未测；失败时附脱敏日志。

## 已知限制

接收帧率是组装后的帧 ID 估计，不等于实际显示 FPS；Surface 提交也不等于面板刷新。音频 RTP 节奏偏差不是跨设备时钟漂移；未实现严格音画同步。缓存容量不是固定延迟。120Hz 是请求值，不保证 Mac 接受或 Pad 实际达到 120FPS。Retina B 布局此前由用户确认可行，但当前候选版本仍需复测。高分辨率优化效果、长期稳定性、最新 Compose 与 JNI 修改均未验证。仅 FFmpeg 视频解码；音频依赖设备 MediaCodec 支持。不得在公开仓库提交密码、私人地址、桌面截图或未脱敏日志。

## 发布门槛

本地测试及 APK 构建成功，关键真机场景通过，记录剩余缺陷并经用户确认后才考虑合并或发布。
