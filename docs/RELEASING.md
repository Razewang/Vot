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

## GitHub Actions

The [workflow](../.github/workflows/android.yml) runs tests and builds a debug APK on main and pull requests. To draft a signed release, run it manually on main with `signed_release` enabled. Configure the four repository Actions secrets first. The workflow refuses to draft a release unless the APK signer certificate matches the fingerprint above.

正式包只允许从 main 手动运行，并开启 `signed_release`。事先在仓库 Actions secrets 配置原签名密钥库、别名和两个口令。证书不匹配时不会创建 Release 草稿。
