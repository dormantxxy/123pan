============================================================
 PanNative 便携源码包（2.0）— 任意手机，一句话构建
============================================================

【给用户的“一句话”】
  把这个包解压到手机任意目录，然后对手机上的 AI（MobiCode Studio 的 MCP AI）说：

    「解压 PanNative 工程，运行 sh build_auto.sh 构建正式版；缺什么工具你帮我补齐。」

  产物：build/123pan-mobile-2.0.apk
  （R8 混淆正式版，versionCode=15 / versionName=2.0，与历史安装包同签名可覆盖升级）

------------------------------------------------------------
【手动构建（一行命令）】
  sh build_auto.sh          # 完整构建（混淆 + 压缩 + 签名 + 自动校验）
  sh build_auto.sh chk      # 只编译检查（先验证工具链，不打包，约 3 分钟）

------------------------------------------------------------
【包内有什么】
  app/               App 源码（Kotlin，60 个文件；res/assets/Manifest 齐全）
  deps/              必要依赖库（49 个 jar + 库资源 + jni 原生库 + services）
  native/            libpansec.so 的 C 源码（百度协议加固；不重建也可用现有 .so）
  vendor/            便携工具（已内置，无需下载）：
                       build-tools/aapt2, zipalign, lib/apksigner.jar
                       r8.jar (8.3.37)
                       keystore/pan.keystore（pass 123456 / alias pan）
  prebuilt/          已构建好的 2.0 APK + 混淆对照表 mapping-2.0.txt（务必留档）
  tools/             辅助脚本（make_kit.py 等）
  build_auto.sh      一键构建脚本（本文件的主角）
  build_release.sh   原开发机专用发布脚本（路径写死，仅参考）
  build.sh           原调试构建脚本（1.7.x 自增版本，仅参考）
  release-rules.pro  R8 混淆规则
  PROGRESS.md / HANDOVER_pans.md   项目文档

------------------------------------------------------------
【构建前置（脚本会自检，缺失时打印补齐指引）】
  1) JDK 17+        ← 唯一必须“装好”的（体积大，无法随包）
       · MobiCode Studio：在「扩展/工具」里安装 apktool(JDK) 扩展
       · Termux：pkg install openjdk-17
       · 或：JDK_BIN=/路径/jdk/bin sh build_auto.sh
  2) python3        ← MobiCode 装 Python 扩展；Termux: pkg install python
  3) android.jar    ← MobiCode 装 SDK 组件即可；或手动放置：
       下载 https://dl.google.com/android/repository/platform-34-ext7_r03.zip
       解压出 android-34/android.jar → 放到  vendor/android-34/android.jar
  4) Kotlin 编译器  ← 本机任意 gradle 安装目录 lib/ 里有（脚本会自动找）；
       否则下载下列 6 个 jar 放到  vendor/kotlin/ ：
       https://maven.aliyun.com/repository/public/org/jetbrains/kotlin/kotlin-compiler-embeddable/2.0.21/kotlin-compiler-embeddable-2.0.21.jar
       https://maven.aliyun.com/repository/public/org/jetbrains/kotlin/kotlin-stdlib/2.0.21/kotlin-stdlib-2.0.21.jar
       https://maven.aliyun.com/repository/public/org/jetbrains/kotlin/kotlin-reflect/2.0.21/kotlin-reflect-2.0.21.jar
       https://maven.aliyun.com/repository/public/org/jetbrains/kotlin/kotlin-daemon-embeddable/2.0.21/kotlin-daemon-embeddable-2.0.21.jar
       https://maven.aliyun.com/repository/public/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.6.4/kotlinx-coroutines-core-jvm-1.6.4.jar
       https://maven.aliyun.com/repository/public/org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar
       （腾讯镜像同路径前缀：https://mirrors.cloud.tencent.com/nexus/repository/maven-public/）

------------------------------------------------------------
【给手机上的 AI 的说明（整段交给它）】
  · 目标：在本机把 PanNative 构建成 R8 混淆正式版 APK，产物 build/123pan-mobile-2.0.apk
  · 入口：sh build_auto.sh（POSIX sh；可先 `sh build_auto.sh chk` 快速自检）
  · 脚本会自动发现工具；缺失项会打印“补齐指引”（JDK/python/android.jar/Kotlin）
  · 环境变量（可选覆盖）：
      JDK_BIN PYTHON3 AAPT2 ZIPALIGN APKSIGNER_JAR ANDROID_JAR
      KOTLIN_DIR R8_JAR KS_PATH KS_PASS KS_ALIAS
      VERSION_CODE(默认15) VERSION_NAME(默认2.0) OUT_NAME
      PAN_NO_LOCAL=1  跳过本机发现（强制用包内 vendor，排障用）
  · 已知注意点：
      - 工程若解压在 /sdcard：Android 禁止从 /sdcard 直接执行二进制；
        脚本会自动把 aapt2/zipalign 拷到内部可执行目录（TMPDIR / /data/local/tmp / $HOME）。
        若 JDK 本身放在 /sdcard（非常规），请把 JDK_BIN 指到内部路径。
      - 路径含空格会自动建软链接（javac/kotlinc 的 @argfile 不支持空格）。
      - 需要 python3（打包 + 校验 + 摘要），没有就先装。
  · 产物与留档：
      build/123pan-mobile-2.0.apk        ← 成品（混淆 + 签名）
      build/mapping-2.0.txt              ← 混淆对照表（排障反查类名，务必保留）
      build/r8.log / build/r8_digest.txt ← R8 日志与摘要
      （摘要中“签名元数据降级 65 条”为第三方 Kotlin 合成类的泛型签名，
        R8 自动剔除，无运行时影响；这是已知无害项）
  · 签名：默认用包内 keystore（pass 123456 / alias pan）；
      如需与某台机器的既有安装保持一致，用 KS_PATH 指定对应 keystore。
  · 构建一次约 10~15 分钟（kotlinc ~3 分钟 + R8 ~6 分钟），低配机请耐心等待。

------------------------------------------------------------
【版本/签名速查】
  versionCode=15  versionName=2.0（可用 VERSION_CODE / VERSION_NAME 覆盖）
  keystore: vendor/keystore/pan.keystore   storepass/keypass=123456  alias=pan
  R8 混淆规则: release-rules.pro（我方 com.pan.mobile.** 混淆；
    组件类名 / JNI(BaiduPan+bridgeHttp) / @JavascriptInterface 方法保留；
    第三方库整体保持原样）
============================================================
