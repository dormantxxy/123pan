============================================================
 PanNative（123云盘 原生客户端）— 构建说明
============================================================

【唯一构建方式：GitHub Actions】
  https://github.com/dormantxxy/123pan/actions
  push 到 main 或手动 workflow_dispatch 即自动构建，产物在 Artifacts。

  工作流：.github/workflows/build.yml
    - JDK 21 + 运行器自带 Android SDK（platforms;android-34 / build-tools;34.0.0）
    - 下载 Kotlin 编译器 2.0.21 与 R8 8.3.37
    - 执行 build.sh（aapt2 → kotlinc → javac → d8 → 重打包 → zipalign → apksigner）
    - versionCode = 755 + run_number（保证能覆盖已装版本）
    - 产物：build/123pan-mobile-<版本>.apk

【签名】
  pan.keystore（密码 123456 / 别名 pan）
  与 123pan-mobile-app 同一把正式签名，可直接覆盖安装。
  签名者证书 SHA-256：97f30962d74b1a52a343623590d7f6970b2df273ed41e46abe7c0d79e8a8b6d5

【本地构建（一般不需要）】
  build.sh 里所有路径都可用环境变量覆盖：
    PROJ_DIR / PROJ_LINK / JDK_BIN / KOTLIN_LIB / BUILD_TOOLS /
    ANDROID_JAR / R8_JAR / KEYSTORE / KEYSTORE_PASS / KEYSTORE_ALIAS / VERSION_CODE

【目录说明】
  app/           App 源码（Kotlin 60 个文件 + res + assets + AndroidManifest）
  deps/          依赖成品（jars 49 个 / res / jni 原生库 / services）
  native/        libpansec.so 的 C 源码（百度协议加固；不重建也可用现有 .so）
  libs/          liquidglass AAR 原始包
  icons/         图标素材（SVG / PNG）
  tools/         辅助脚本（依赖解析、图标转换、缺失类扫描）
  build.sh       构建脚本（CI 实际执行的就是它）
  测试证据/      API 实测样本（.gitignore 排除，含账号数据，勿提交）

【历史文档】
  HANDOVER_pans.md   跨盘（移动云盘/天翼/百度）修复交接
  PROGRESS.md        开发进度流水
  底栏适配.txt       底栏适配笔记
