# Release checklist / 发布检查

## Local signing / 本地签名

Use the existing release key for updates. Store the keystore and credentials outside this repository. Keep an encrypted offline backup and verify recovery before publishing.

升级包必须使用原正式签名。密钥库与口令放在仓库外，发布前请单独做加密离线备份并验证可恢复。

1. Increment `versionCode` and set `versionName` in `app/build.gradle.kts`. Use a tag such as `v0.4.2` that matches the name.
2. Set `DOTVOICE_KEYSTORE` to an absolute path. Provide `DOTVOICE_KEY_ALIAS`, `DOTVOICE_STORE_PASSWORD` and `DOTVOICE_KEY_PASSWORD` through the environment. Never commit values.
3. Build on JDK 17 with Android SDK 36 and Build Tools 36.0.0. Verify the signing certificate against the previously published fingerprint.
4. Attach the APK, bridge archive and checksum file to a GitHub draft targeting the tested commit. Review changes before publishing.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease --no-daemon
version=v0.4.2
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk "dist/DotVoice-$version.apk"
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --verbose --print-certs "dist/DotVoice-$version.apk"
git archive --format=zip -o "dist/dotdot-livekit-bridge-$version.zip" HEAD dotdot-livekit-bridge LICENSE
(cd dist && sha256sum "DotVoice-$version.apk" "dotdot-livekit-bridge-$version.zip" > SHA256SUMS.txt)
```

Release certificate SHA-256 / 正式签名证书指纹

```text
A4:D7:08:E1:50:FB:68:E0:D4:2C:0B:B2:98:52:C5:8D:34:CA:89:09:42:3B:12:14:CA:50:83:05:2F:61:70:B8
```

## Optional GitHub Actions / 可选自动构建

The [workflow template](ci/android.yml) is inactive until installed at `.github/workflows/android.yml`. Once installed, it verifies Android and the bridge on main and pull requests. Its tag job requires four Actions secrets before a tag push. Use `DOTVOICE_KEYSTORE_BASE64` for the base64 keystore plus the alias and two password variables above. The job creates a **draft**. Choose either local signing or the tag workflow for a given release.

工作流模板未启用。放到 `.github/workflows/android.yml` 后，推送 main 或提交 PR 会运行 Android 与桥接测试。仅在选择云端签名时配置四项 Actions secrets，分别为密钥库的 Base64 内容、别名、库口令与密钥口令。推送版本标签前完成配置。标签任务只创建草稿，同一版本不要重复使用两条发布路径。
