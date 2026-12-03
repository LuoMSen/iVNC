# MacLink / iVNC 可复现编译环境
## 范围
以 Apple Silicon macOS 为主机，保持 0.19.0 应用源码和现有工具链不变。基线 5c429200f06353dc029633d0058d6d56ed2983d9。本文是经源码核对的操作规程，尚未在实际 Mac 执行，不代表编译通过或 APK 字节级可复现。
## 固定版本
JDK Temurin 17.0.21+9、Android command line tools 13114758、Gradle 8.11.1（以上下载 SHA256 见 scripts/toolchain-lock.json）；AGP 8.9.2、SDK API35、Build Tools 35.0.0、NDK 28.2.13676358、CMake 3.22.1、Java17、C++17、arm64-v8a、minSdk31。FFmpeg 9.0 源码 SHA256 见 scripts/build-video.sh；LibVNCClient 上游 commit 98aaee0560baa0332339b2ef464ea96ed9b9b28c，补丁由 prepare-libvncclient.py 应用到 .dev 副本。
## 主机前置条件
macOS arm64、Git、Python3、make、tar、unzip、shasum、可访问 GitHub/Google Maven/SDK/Gradle 下载站。建议预留 20GB 磁盘。缺少命令时按 macOS 提示安装 Command Line Tools。SDK 许可由用户阅读并接受，不自动代签。无需 Android Studio。
## 初始化与构建
```bash
git clone --branch develop --recurse-submodules https://github.com/LuoMSen/iVNC.git
cd iVNC
git rev-parse HEAD
git submodule status --recursive
uname -sm
python3 --version
make --version
bash scripts/bootstrap.sh
bash scripts/bootstrap-native.sh
source scripts/env.sh
sdkmanager --sdk_root="$ANDROID_HOME" 'cmake;3.22.1'
java -version
gradle --version
sdkmanager --sdk_root="$ANDROID_HOME" --list_installed
bash scripts/test-hp.sh
bash scripts/build-native-client.sh
```
bootstrap 下载工具到 .dev 并创建本地 debug keystore；bootstrap-native 安装 NDK；显式安装 CMake 避免依赖隐式下载。build-native-client 准备 LibVNCClient、编译 FFmpeg/JNI、assembleDebug。build-video.sh 使用 darwin-x86_64 NDK 目录名（不代表实际二进制一定是 x86）；若执行失败，先检查 file 命令输出及 Rosetta 需求，不擅自安装。
## 验证与记录
```bash
APK=android/native-app/build/outputs/apk/debug/native-app-debug.apk
test -s "$APK"
"$ANDROID_HOME/build-tools/35.0.0/apksigner" verify --verbose --print-certs "$APK"
shasum -a 256 "$APK"
unzip -l "$APK" | grep 'lib/arm64-v8a/'
git status --short
```
检查 ivncrfb、ivncvideo、avcodec、avutil、swscale。记录 commit、子模块 SHA、macOS 版本、工具版本、测试输出、APK SHA256、签名证书指纹。保留 .dev/native-video/build.log 和 install.log；失败时记录原始错误，勿提交密码或私钥。
## 安装注意
原 applicationId dev.ivnc.nativeclient；本地新生成签名可能与原版 APK 不一致。不要直接卸载原版或覆盖用户数据。先确认签名；如冲突，待用户批准后使用独立 applicationId 的开发构建，或使用备用设备。adb 安装命令仅在确认后执行：bash scripts/device.sh install -r android/native-app/build/outputs/apk/debug/native-app-debug.apk。
## 可复现性边界
platform-tools 未固定具体版本；SDK 包由 sdkmanager 下载，Gradle 传递依赖未独立锁定；本地签名和构建时间可能造成 APK 哈希差异。当前目标是同源码同工具链可重复成功构建，不承诺字节级一致。需实际干净环境构建两次并比较结果。当前状态：文档与版本核对完成，主机安装、测试、APK 构建均待执行。
