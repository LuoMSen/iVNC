# iVNC 原生客户端源码架构（中文）

## 1. 审查基线与范围
基线 develop commit 9a845ad5ffb2c4a3ba8ffe2754fae8e41b6e123f。Gradle versionName 0.19.0、versionCode 20；NATIVE-CLIENT.md 的 HP 章节描述 0.18，不应混淆。已读取完整目录树及核心 Java/C++ 协议文件；其余辅助文件按名称归类，尚未逐行审计。未构建、未抓包、未执行测试。本文描述客户端实现，不是 Apple 官方协议规范。

## 2. 目录与构建
android/native-app 为应用模块，Java 17、compile/target SDK 35、min SDK 31、NDK 28.2.13676358、CMake 3.22.1、arm64-v8a。applicationId dev.ivnc.nativeclient。CMake 将 LibVNCClient 静态链接到 ivncrfb；FFmpeg 与 ivncvideo 通过 native-libs 打包，具体构建见 scripts/build-video.sh（待审）。third_party/libvncserver 是子模块；third_party/ffmpeg 保存源码。scripts/prepare-libvncclient.py 准备补丁后的 .dev/libvncclient-source。发布签名目前使用项目本地 debug keystore；后续需独立签名策略。

## 3. Java 文件地图
路径前缀 [J](../android/native-app/src/main/java/dev/ivnc/nativeclient/)。
| 文件 | 职责 |
|---|---|
| NativeActivity | Activity、TextureView、连接对话框、事件、生命周期、输入接线 |
| NativeConnection | 单线程会话执行、epoch 过滤过期回调、Surface/前后台管理 |
| NativeRfb | ivncrfb JNI 接口、连接/输入/剪贴板 |
| NativeVideo | 加载 avutil/swscale/avcodec/ivncvideo，解码与呈现 JNI |
| HighPerformance | 两个 UDP socket、协商、媒体线程、反馈、恢复 |
| HpOffer | 虚拟显示请求、Offer 构造、Answer 解析 |
| HpWire | protobuf 子集、zlib、网络字节序 |
| HpPlist | bplist00 字典编码与有界解析 |
| HpSrtp | AES-CTR、HMAC-SHA1、重放防护、RTP/SRTCP |
| HpVideo | DON 排序、NAL 单包/AP/FU 重组 |
| HpFeedback | RTCP 反馈构造（待逐行审） |
| ProfileStore | Android Keystore、AES/GCM 加密单个配置 |
| ConnectionProfile / SavedConnection | 连接配置、保存与恢复（待逐行审） |
| AppleAuth / AppleTunnel | 认证加密与控制记录（待逐行审） |
| ApplePasteboard / ClipboardSync | 剪贴板编码与同步（待逐行审） |
| CursorOverlay / DesktopViewport / ViewportMath / ViewportRenderer | 光标、视口、坐标和显示变换（待逐行审） |
| NativeTrackpad / NativeKeyboard / RemoteKeyInput | 触控、键盘、远程输入（待逐行审） |
| KeyboardDock / KeyRepeater / RepeatingKeys | 键盘工具栏与按键重复（待逐行审） |
| ScrollSettings / ViewerControls / DebugLog | 滚动设置、查看器控制、诊断（待逐行审） |

## 4. C++ 文件地图
路径前缀 [C](../android/native-app/src/main/cpp/)。
| 文件 | 职责 |
|---|---|
| native-session.cpp/.h | LibVNCClient 会话、输入队列、标准帧缓冲、生命周期 |
| native-jni.cpp | NativeRfb 接口与 C++ 会话桥接 |
| apple-auth.cpp | 注册 Type-33 认证、RSA 公钥请求、Java 加密凭据 |
| apple-session.cpp | 3.889、ServerInit、会话选择、编码声明、初始化 |
| apple-transport.cpp | 加密 TCP 记录读写、1103 握手及切换 |
| apple-hp.cpp | HP Java 对象创建、1010/1110 元数据、Offer 发送、虚拟显示 |
| apple-display.cpp / apple-keyboard.cpp / apple-clipboard.cpp | 显示元数据、键盘、剪贴板（待逐行审） |
| video-decoder.cpp/.h | FFmpeg HEVC 解码、RGBA stripe 合成、ANativeWindow |
| video-jni.cpp | NativeVideo 桥接（待逐行审） |
| CMakeLists.txt | ivncrfb 构建、LibVNCClient 链接 |

## 5. 调用链
NativeActivity.connect → NativeConnection.connect/start → NativeRfb.create/run → NativeSession::run → rfbClientConnect → startHighPerformance（HP 时）→ rfbClientInitialise。
NativeConnection 仅在 wanted、foreground、有效 Surface、profile 齐备时启动；suspend 增加 epoch 并 stop，worker finally destroy。回调投递主线程并检查 epoch。手动断开清除 wanted/profile；永久错误阻止重连。
Standard 由 LibVNCClient framebuffer → NativeSession::present → ANativeWindow；HP 则由 Java UDP → NativeVideo → FFmpeg → 同一 Surface，标准 framebuffer 完成回调在 HP 时不呈现。输入仍走 NativeRfb 的 TCP 控制路径。

## 6. HPSS 启动：真实源码顺序
依据 [apple-session.cpp](../android/native-app/src/main/cpp/apple-session.cpp)、[apple-transport.cpp](../android/native-app/src/main/cpp/apple-transport.cpp)、[apple-hp.cpp](../android/native-app/src/main/cpp/apple-hp.cpp)、[HpOffer.java](../android/native-app/src/main/java/dev/ivnc/nativeclient/HpOffer.java)。
1. HP checkbox 写入 ConnectionProfile；NativeRfb.highPerformance 设置 native 标志。TCP 连接后、RFB 初始化前，startHighPerformance 创建 Java 媒体对象，绑定本地 UDP 5900/5901。
2. 增强模式要求服务端 3.889；Type-33 认证使用 RSA 公钥请求及 Java 加密凭据；ClientInit 为 0xc1。
3. ServerInit 检查 bytes[9] & 0x0c == 0x0c。若 flags & 4，读取会话信息，HP 选择 command=2，检查 allowed bit 2，发送 74 字节请求（offset 1=72、3=1、8=2），等待 status 0/4。
4. ivncAppleSetupBefore 先发送 virtualDisplay()，再发 viewer（33）、mode（10）、display（13）消息。
5. ivncAppleEncodings 在标准编码及 Apple 元数据之外声明 1010（首位）、1110（末位）；SetupAfter 请求加密及 server-pushed 更新。
6. 服务端 1103 rectangle 带 36 字节握手；AppleTunnel.prepare；当前明文 framebuffer update 完成后发送明文 ACK，切换 encryptionActive。
7. 1110 rectangle body 至少 16 字节触发 HighPerformance.newOffer。1010 body 若长度≥20 且 u16(0)==1，读取远端端口 offset 8/14；否则作为 Answer。两者均由 apple-hp.cpp 先读 u16 body 长度再转 Java。
8. pollHighPerformance 只在 encryptionActive 时取出 Offer 并 WriteToRFBServer；apple-transport 将其封装为加密控制记录。因此下列偏移是加密前逻辑消息，不是抓包可见的明文字节。
9. Answer 建立媒体加密上下文与 assembler；UDP 视频开始处理。实际网络报文到达次序仍需真机抓包验证。

## 7. Virtual Display：196 字节（大端）
| 偏移（十进制） | 长度 | 值 |
|---|---:|---|
| 0 | 1 | 29 (0x1d) |
| 1 | 1 | 0 |
| 2 | 2 | 192（总长度减4） |
| 4,6 | 各2 | 1,1 |
| 8 | 4 | 0 |
| 12 | 2 | 184 |
| 14 | 30 | ASCII Screen Sharing Virtual Display |
| 142,146 | 各4 | float 1920*25.4/132、1080*25.4/132 |
| 150,154 | 各4 | 7680、4320 |
| 164,166 | 各2 | 7、1 |
| 168,172,176,180 | 各4 | 1920、1080、1920、1080 |
| 184 | 8 | double 60 |
| 192 | 4 | 0 |
未写入区域为零。60 是请求中的值，不是实测 FPS；物理尺寸与其他常量的 Apple 官方语义未证实。

## 8. HP Offer：类型 28 (0x1c)
HpOffer.build 使用 ByteBuffer 默认大端。设 A/V 为音频/视频 bplist 字节数。
| 偏移 | 长度 | 值 |
|---|---:|---|
| 0,1 | 各1 | 28,0 |
| 2 | 2 | 总长度减4 |
| 4 | 2 | 3 |
| 6 | 4 | 13 |
| 10,12 | 各2 | A,V |
| 14 | 6 | 零 |
| 20 | 16 | 随机会话 UUID 字节 |
| 36 | 92 | 音频密钥材料 |
| 128 | A | 音频 bplist |
| 128+A | 92 | 视频密钥材料 |
| 220+A | V | 视频 bplist |
总长度 220+A+V。每个 92 字节块由两个 46 字节方向块组成（32 字节 key + 14 字节 salt）；HpSrtp.from incoming 使用后半块。每次协商随机生成材料、非零 SSRC、CallID；不得记录真实密钥。

bplist00 字典包含 avcMediaStreamOptionRemoteEndpointInfo（protobuf）、avcMediaStreamNegotiatorMode（音频8、视频7）、avcMediaStreamNegotiatorMediaBlob（zlib 压缩 protobuf）、avcMediaStreamOptionCallID。EndpointInfo 硬编码 Mac13,1 / 2235.63.5.2 / 26A428；这是客户端模板，不是实际安卓型号。视频 blob 声明 payload 123 与 100，运行时视频仅接受 100。blob 内还有 Viceroy 1.7.0、NTP 时间和多组常量，未知字段不猜测官方含义。

## 9. HP Answer
body 至少18字节；offset 8/10 为音视频 bplist 长度；从18开始依次解析两个字典，解压 MediaBlob，取 protobuf 音频字段3、视频字段5；嵌套字段1为各自 SSRC，视频字段4/5/6为 width/height/stripes。限制宽高1..4096、总像素≤8388608、stripe 1..64。Answer 未解析新的密钥块，媒体上下文使用本次 Offer 材料。

## 10. 媒体线程与解码
HighPerformance 两个 UDP 接收线程过滤非 TCP 对端 IP、最大2048字节；队列4096。单 worker 串行处理加密、重组、解码与反馈，每轮最多64包，sleep 2ms。channel0 仅跟踪音频 RTP 序号，不播放；channel1 接受 payload 100。HpSrtp 使用 AES/CTR/NoPadding、HmacSHA1、64位 replay 窗口。HpVideo 根据扩展头及 DON 重组 Annex B NAL，支持单 NAL、AP、FU；按 DON 顺序交给 NativeVideo.decodeOnly。
VideoDecoder 通过 avcodec_find_decoder(AV_CODEC_ID_HEVC)，thread_count=1、FF_THREAD_SLICE、LOW_DELAY；未配置 MediaCodec 或硬件设备上下文，当前路径为 FFmpeg 软件解码式实现（最终库配置仍待核查）。sws_scale 转 RGBA，按 stripe*frame.height 写入完整缓冲；首次需全部 stripe，之后允许局部更新。present 每至少8ms尝试一次，ANativeWindow_lock 后逐行复制并 post；post 计数不等于实际显示 FPS。
每 picture ACK；约50ms rate feedback、1000ms report/metrics；3秒无 picture 重新 Offer，30秒窗口内限制恢复次数；协商8秒超时。错误提示用户选择 Standard 重连，不是自动降级。

## 11. 测试与后续改动
[HpProtocolTest.java](../android/native-app/tests/HpProtocolTest.java) 验证独立 blob 向量、Answer、Offer framing/offset、虚拟显示尺寸、plist 截断、SRTP/SRTCP 篡改/重放/回绕及 HEVC AP/FU 重组。scripts/test-hp.sh 为入口（尚未运行）。debug instrumentation 有 HighPerformanceInstrumentation、SyntheticHpPeer、NativeIntegrationInstrumentation、SavedSessionInstrumentation、ViewerUxInstrumentation 等；需核查执行方法。
首版 UI 优先修改 NativeActivity、ViewerControls、KeyboardDock 及新增资源；交互再改 NativeTrackpad、ViewportMath 等；保持 NativeRfb/NativeVideo 接口、apple-*、Hp* 与第三方依赖不变。先建立可复现构建和真机基线，再改代码。
注意：HPSS 私有协议依赖当前 macOS 行为；硬编码模板、固定 UDP 端口、软件解码及单会话配置是后续研究点，不是已确认缺陷。不得未经测试更改。
